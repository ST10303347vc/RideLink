package com.app.ridelink.data.repository

import com.app.ridelink.data.model.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QueryDocumentSnapshot
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.UUID
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

sealed class MessagingResult {
    data class Success<T>(val data: T) : MessagingResult()
    data class Error(val message: String) : MessagingResult()
    object Loading : MessagingResult()
}

@Singleton
class MessagingRepository @Inject constructor(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth
) {

    private val conversationsCollection = firestore.collection("conversations")
    private val usersCollection = firestore.collection("users")
    private val messagesCollection = firestore.collection("messages")

    // --- Private Helper Functions ---

    /**
     * Fetches user data from Firestore synchronously (used within transaction/map)
     */
    private suspend fun getUserData(userId: String): User? {
        return try {
            usersCollection.document(userId).get().await().toObject(User::class.java)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Maps raw Firestore conversation documents to the rich ConversationWithParticipant model.
     */
    private fun mapConversationDocuments(
        documents: List<QueryDocumentSnapshot>,
        currentUserId: String
    ): List<ConversationWithParticipant> {
        val conversations = documents.mapNotNull { it.toObject(Conversation::class.java).copy(id = it.id) }
        val userMap = mutableMapOf<String, User>()

        // Collect all unique participant IDs
        val participantIds = conversations.mapNotNull { conversation ->
            if (conversation.user1Id == currentUserId) conversation.user2Id else conversation.user1Id
        }.distinct()

        // Fetch users (Simplified synchronous fetch for mapping. For prod, optimize this.)
        participantIds.forEach { id ->
            usersCollection.document(id).get().addOnSuccessListener { snapshot ->
                snapshot.toObject(User::class.java)?.let { userMap[it.id] = it }
            }
        }

        return conversations.mapNotNull { conversation ->
            val participantId = if (conversation.user1Id == currentUserId) conversation.user2Id else conversation.user1Id
            val participant = userMap[participantId]

            val participantName = participant?.displayName ?: "Unknown User"
            val participantPhotoUrl = participant?.photoUrl

            ConversationWithParticipant(
                id = conversation.id,
                user1Id = conversation.user1Id,
                user2Id = conversation.user2Id,
                rideId = conversation.rideId,
                lastMessage = conversation.lastMessage,
                lastMessageTimestamp = conversation.lastMessageTimestamp?.time ?: 0L,
                lastMessageSenderId = conversation.lastMessageSenderId,
                unreadCount = conversation.unreadCount,
                isActive = conversation.isActive,
                participantName = participantName,
                participantPhotoUrl = participantPhotoUrl,
                participantId = participantId
            )
        }
    }

    // --- Public Repository Functions (Firestore) ---

    /**
     * Get all conversations for a user (Real-time Flow)
     */
    fun getConversationsForUser(userId: String): Flow<List<ConversationWithParticipant>> = callbackFlow {
        val query1 = conversationsCollection
            .whereEqualTo("user1Id", userId)
            .whereEqualTo("isActive", true)
        val query2 = conversationsCollection
            .whereEqualTo("user2Id", userId)
            .whereEqualTo("isActive", true)

        val allDocuments = mutableSetOf<QueryDocumentSnapshot>()
        var snapshot2: List<QueryDocumentSnapshot> = emptyList()

        // Listener for the first query
        val listener1 = query1
            .orderBy("lastMessageTimestamp", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot1, error1 ->
                if (error1 != null) {
                    close(error1)
                    return@addSnapshotListener
                }

                // Execute the second query synchronously inside the first listener
                query2.orderBy("lastMessageTimestamp", Query.Direction.DESCENDING).get().addOnSuccessListener { snap2 ->
                    snapshot2 = snap2.documents.filterIsInstance<QueryDocumentSnapshot>()

                    allDocuments.clear()
                    snapshot1?.forEach { allDocuments.add(it) }
                    snapshot2.forEach { allDocuments.add(it) }

                    val sortedDocuments = allDocuments.sortedByDescending { it.getDate("lastMessageTimestamp") }

                    val result = mapConversationDocuments(
                        documents = sortedDocuments,
                        currentUserId = userId
                    )
                    trySend(result)
                }.addOnFailureListener { error2 ->
                    close(error2)
                }
            }

        awaitClose { listener1.remove() }
    }

    /**
     * Get messages for a specific conversation (Real-time Flow)
     */
    fun getMessagesForConversation(conversationId: String): Flow<List<MessageWithSender>> = callbackFlow {
        val query = messagesCollection
            .whereEqualTo("conversationId", conversationId)
            .orderBy("timestamp", Query.Direction.ASCENDING)

        val subscription = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                close(error)
                return@addSnapshotListener
            }

            snapshot?.let {
                val messages = it.documents.mapNotNull { doc -> doc.toObject(Message::class.java)?.copy(id = doc.id) }
                val senderIds = messages.map { msg -> msg.senderId }.distinct()

                // If there are no messages, send an empty list and exit
                if (senderIds.isEmpty()) {
                    trySend(emptyList())
                    return@let
                }

                // 1. Create a list of fetch tasks for all unique sender IDs
                val fetchTasks = senderIds.map { id ->
                    usersCollection.document(id).get()
                }

                // 2. Use Tasks.whenAllSuccess to wait for all user fetches to complete
                //    before proceeding with the message mapping.
                com.google.android.gms.tasks.Tasks.whenAllSuccess<com.google.firebase.firestore.DocumentSnapshot>(fetchTasks)
                    .addOnSuccessListener { snapshots ->
                        // 3. Build the sender map after all tasks are successful
                        val senderMap = snapshots.mapNotNull { userSnapshot ->
                            userSnapshot.toObject(User::class.java)?.let { it.id to it }
                        }.toMap()

                        // 4. Map messages to MessageWithSender using the now-populated senderMap
                        val messagesWithSender = messages.mapNotNull { msg ->
                            val sender = senderMap[msg.senderId]
                            if (sender != null) {
                                MessageWithSender(
                                    id = msg.id,
                                    conversationId = msg.conversationId,
                                    senderId = msg.senderId,
                                    receiverId = msg.receiverId,
                                    content = msg.content,
                                    messageType = msg.messageType,
                                    timestamp = msg.timestamp?.time ?: 0L,
                                    isRead = msg.isRead,
                                    isDelivered = msg.isDelivered,
                                    rideId = msg.rideId,
                                    senderName = sender.displayName ?: sender.email,
                                    senderPhotoUrl = sender.photoUrl
                                )
                            } else {
                                null // Ignore messages where sender data couldn't be fetched
                            }
                        }

                        trySend(messagesWithSender)

                    }.addOnFailureListener { e ->
                        // Handle failure if user data fetching fails
                        close(e)
                    }
            }
        }

        awaitClose { subscription.remove() }
    }

    /**
     * Get conversation details with participant info (Real-time Flow)
     */
    fun getConversationDetails(conversationId: String): Flow<ConversationDetails?> = callbackFlow {
        val currentUserId = auth.currentUser?.uid ?: return@callbackFlow

        val subscription = conversationsCollection.document(conversationId).addSnapshotListener { snapshot, error ->
            if (error != null) {
                close(error)
                return@addSnapshotListener
            }

            snapshot?.toObject(Conversation::class.java)?.copy(id = snapshot.id)?.let { conversation ->
                val participantId = if (conversation.user1Id == currentUserId) conversation.user2Id else conversation.user1Id

                // Fetch participant and last message asynchronously
                usersCollection.document(participantId).get().addOnSuccessListener { userSnapshot ->
                    val participant = userSnapshot.toObject(User::class.java)

                    messagesCollection
                        .whereEqualTo("conversationId", conversationId)
                        .orderBy("timestamp", Query.Direction.DESCENDING)
                        .limit(1)
                        .get()
                        .addOnSuccessListener { messageSnapshot ->
                            val lastMessage = messageSnapshot.documents.firstOrNull()?.toObject(Message::class.java)?.copy(id = messageSnapshot.documents.first().id)

                            if (participant != null) {
                                trySend(ConversationDetails(conversation, participant, lastMessage))
                            } else {
                                trySend(null)
                            }
                        }
                }
            } ?: trySend(null)
        }

        awaitClose { subscription.remove() }
    }


    /**
     * Send a message (Transactional Write)
     */
    suspend fun sendMessage(
        conversationId: String,
        senderId: String,
        receiverId: String,
        content: String,
        messageType: MessageType = MessageType.TEXT,
        rideId: String? = null
    ): MessagingResult {
        return try {
            val messageRef = messagesCollection.document(UUID.randomUUID().toString())
            val conversationRef = conversationsCollection.document(conversationId)
            val timestamp = Date()

            firestore.runTransaction { transaction ->
                val conversation = transaction.get(conversationRef).toObject(Conversation::class.java)

                if (conversation == null) {
                    throw Exception("Conversation not found")
                }

                val message = Message(
                    id = messageRef.id,
                    conversationId = conversationId,
                    senderId = senderId,
                    receiverId = receiverId,
                    content = content,
                    messageType = messageType,
                    timestamp = timestamp,
                    rideId = rideId
                )

                // 1. Write the new message
                transaction.set(messageRef, message)

                // 2. Update the conversation document atomically
                val newUnreadCount = if (conversation.lastMessageSenderId == senderId) {
                    conversation.unreadCount
                } else {
                    conversation.unreadCount + 1
                }

                transaction.update(
                    conversationRef,
                    mapOf(
                        "lastMessage" to content,
                        "lastMessageTimestamp" to timestamp,
                        "lastMessageSenderId" to senderId,
                        "unreadCount" to newUnreadCount
                    )
                )
            }.await()

            MessagingResult.Success(Unit)
        } catch (e: Exception) {
            MessagingResult.Error(e.message ?: "Failed to send message")
        }
    }

    /**
     * Create or get existing conversation between two users
     */
    suspend fun createOrGetConversation(
        user1Id: String,
        user2Id: String,
        rideId: String? = null
    ): MessagingResult {
        val sortedUserIds = listOf(user1Id, user2Id).sorted()
        val normalizedUser1 = sortedUserIds[0]
        val normalizedUser2 = sortedUserIds[1]

        return try {
            val existingSnapshot = conversationsCollection
                .whereEqualTo("user1Id", normalizedUser1)
                .whereEqualTo("user2Id", normalizedUser2)
                .whereEqualTo("rideId", rideId)
                .get()
                .await()

            val existingConversation = existingSnapshot.documents.firstOrNull()?.toObject(Conversation::class.java)?.copy(id = existingSnapshot.documents.first().id)

            if (existingConversation != null) {
                MessagingResult.Success(existingConversation)
            } else {
                val newConversation = Conversation(
                    user1Id = normalizedUser1,
                    user2Id = normalizedUser2,
                    rideId = rideId,
                    lastMessageTimestamp = Date() // Use Firestore Server Timestamp
                )

                val docRef = conversationsCollection.document()
                val finalConversation = newConversation.copy(id = docRef.id)
                docRef.set(finalConversation).await()
                MessagingResult.Success(finalConversation)
            }
        } catch (e: Exception) {
            MessagingResult.Error(e.message ?: "Failed to create conversation")
        }
    }

    /**
     * Mark messages as read (Batch Write)
     */
    suspend fun markMessagesAsRead(conversationId: String, userId: String): MessagingResult {
        return try {
            val messagesQuery = messagesCollection
                .whereEqualTo("conversationId", conversationId)
                .whereEqualTo("receiverId", userId)
                .whereEqualTo("isRead", false)
                .get().await()

            val batch = firestore.batch()

            messagesQuery.documents.forEach { doc ->
                batch.update(doc.reference, "isRead", true)
            }

            // Reset unread count on the conversation
            val conversationRef = conversationsCollection.document(conversationId)
            batch.update(conversationRef, "unreadCount", 0)

            batch.commit().await()

            MessagingResult.Success(Unit)
        } catch (e: Exception) {
            MessagingResult.Error(e.message ?: "Failed to mark messages as read")
        }
    }

    /**
     * Get total unread message count for user (Sync check)
     */
    suspend fun getUnreadMessageCount(userId: String): Int {
        return try {
            val query1 = conversationsCollection.whereEqualTo("user1Id", userId)
            val query2 = conversationsCollection.whereEqualTo("user2Id", userId)

            val snapshot1 = query1.whereGreaterThan("unreadCount", 0).get().await()
            val snapshot2 = query2.whereGreaterThan("unreadCount", 0).get().await()

            val total = snapshot1.sumOf { it.getLong("unreadCount")?.toInt() ?: 0 } +
                    snapshot2.sumOf { it.getLong("unreadCount")?.toInt() ?: 0 }

            total
        } catch (e: Exception) {
            0
        }
    }

    /**
     * Send automated ride status message
     */
    suspend fun sendRideStatusMessage(
        conversationId: String,
        senderId: String,
        receiverId: String,
        messageType: MessageType,
        rideId: String
    ): MessagingResult {
        val content = when (messageType) {
            MessageType.RIDE_REQUEST -> "Ride request sent"
            MessageType.RIDE_ACCEPTED -> "Ride request accepted"
            MessageType.RIDE_CANCELLED -> "Ride has been cancelled"
            MessageType.PICKUP_ARRIVED -> "Driver has arrived at pickup location"
            MessageType.RIDE_STARTED -> "Ride has started"
            MessageType.RIDE_COMPLETED -> "Ride completed successfully"
            else -> "Ride status update"
        }

        return sendMessage(
            conversationId = conversationId,
            senderId = senderId,
            receiverId = receiverId,
            content = content,
            messageType = messageType,
            rideId = rideId
        )
    }
}
