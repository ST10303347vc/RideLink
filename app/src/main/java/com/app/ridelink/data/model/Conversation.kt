package com.app.ridelink.data.model

import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.util.Date

@IgnoreExtraProperties
data class Conversation(
    val id: String = "",
    val user1Id: String = "",
    val user2Id: String = "",
    val rideId: String? = null,
    val lastMessage: String? = null,
    @ServerTimestamp
    val lastMessageTimestamp: Date? = null, // Use Date for Firestore timestamping
    val lastMessageSenderId: String? = null,
    val unreadCount: Int = 0,
    val isActive: Boolean = true,
    @ServerTimestamp
    val createdAt: Date? = null
) {
    // Required no-argument constructor for Firestore deserialization
    constructor() : this("")
}

// Data class used for displaying the conversation list in the UI (combined Firestore data)
data class ConversationWithParticipant(
    val id: String,
    val user1Id: String,
    val user2Id: String,
    val rideId: String?,
    val lastMessage: String?,
    val lastMessageTimestamp: Long, // Use Long for UI display logic (easier than Date)
    val lastMessageSenderId: String?,
    val unreadCount: Int,
    val isActive: Boolean,

    val participantName: String,
    val participantPhotoUrl: String?,
    val participantId: String
)

// Data class for detailed chat screen (combines Conversation + User + Message)
data class ConversationDetails(
    val conversation: Conversation,
    val participant: User,
    val lastMessage: Message?
)