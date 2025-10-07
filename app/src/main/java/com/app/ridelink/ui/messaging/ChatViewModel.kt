package com.app.ridelink.ui.messaging

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.ridelink.data.model.*
import com.app.ridelink.data.repository.MessagingRepository
import com.app.ridelink.data.repository.MessagingResult
import com.app.ridelink.auth.AuthenticationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import android.util.Log
import javax.inject.Inject

data class ChatUiState(
    val messages: List<MessageWithSender> = emptyList(),
    val conversationDetails: ConversationDetails? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isSendingMessage: Boolean = false,
    val currentUserId: String? = null
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val messagingRepository: MessagingRepository,
    private val authenticationManager: AuthenticationManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val currentConversationIdFlow = MutableStateFlow<String?>(null)

    init {
        // 1. Observe current user ID for authentication context
        viewModelScope.launch {
            authenticationManager.currentUser.collect { user ->
                _uiState.value = _uiState.value.copy(currentUserId = user?.id)
            }
        }

        // 2. Combine all necessary real-time flows based on the conversation ID
        currentConversationIdFlow
            .filterNotNull()
            .combine(_uiState.filter { it.currentUserId != null }.map { it.currentUserId!! }) { conversationId, currentUserId ->
                // Create a Flow that combines conversation details and messages for the specific conversation
                try {
                    val detailsFlow = messagingRepository.getconversa(conversationId)
                        .map { it ?: throw Exception("Conversation details not found.") }

                    val messagesFlow = messagingRepository.getMessagesForConversation(conversationId)

                    detailsFlow.combine(messagesFlow) { details, messages ->
                        details to messages
                    }.catch { e ->
                        Log.e("RideLink", "ChatViewModel: Error combining flows: ${e.message}")
                        emit(null to emptyList<MessageWithSender>()) // Emit empty on failure
                    }
                } catch (e: Exception) {
                    Log.e("RideLink", "ChatViewModel: Error setting up flows: ${e.message}")
                    flowOf(null to emptyList<MessageWithSender>()) // Return flow of null/empty on setup failure
                }
            }
            .flattenConcat()
            .filterNotNull()
            .onEach { (details, messages) ->
                _uiState.update { currentState ->
                    currentState.copy(
                        conversationDetails = details,
                        messages = messages,
                        isLoading = false,
                        error = null
                    )
                }
                // Mark messages as read whenever a new batch arrives
                currentConversationIdFlow.value?.let { markMessagesAsRead(it) }
            }
            .catch { e ->
                _uiState.update { currentState ->
                    currentState.copy(
                        error = e.message ?: "Real-time chat update failed.",
                        isLoading = false
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Set the conversation ID to start listening for real-time updates.
     */
    fun loadConversation(conversationId: String) {
        Log.d("RideLink", "ChatViewModel: Loading conversation with ID: $conversationId")
        _uiState.value = _uiState.value.copy(isLoading = true, error = null)
        currentConversationIdFlow.value = conversationId
    }

    /**
     * Send a text message
     */
    fun sendMessage(content: String) {
        val conversationId = currentConversationIdFlow.value ?: return
        val currentUserId = _uiState.value.currentUserId ?: return
        val participantId = _uiState.value.conversationDetails?.participant?.id ?: return

        if (content.isBlank()) return

        _uiState.value = _uiState.value.copy(isSendingMessage = true)

        viewModelScope.launch {
            val result = messagingRepository.sendMessage(
                conversationId = conversationId,
                senderId = currentUserId,
                receiverId = participantId,
                content = content.trim(),
                messageType = MessageType.TEXT
            )

            _uiState.update { currentState ->
                currentState.copy(
                    isSendingMessage = false,
                    error = if (result is MessagingResult.Error) result.message else null
                )
            }
        }
    }

    /**
     * Send a location message
     */
    fun sendLocationMessage(latitude: Double, longitude: Double) {
        val conversationId = currentConversationIdFlow.value ?: return
        val currentUserId = _uiState.value.currentUserId ?: return
        val participantId = _uiState.value.conversationDetails?.participant?.id ?: return

        _uiState.value = _uiState.value.copy(isSendingMessage = true)

        viewModelScope.launch {
            val locationContent = "Location: $latitude, $longitude"
            val result = messagingRepository.sendMessage(
                conversationId = conversationId,
                senderId = currentUserId,
                receiverId = participantId,
                content = locationContent,
                messageType = MessageType.LOCATION
            )

            _uiState.update { currentState ->
                currentState.copy(
                    isSendingMessage = false,
                    error = if (result is MessagingResult.Error) result.message else null
                )
            }
        }
    }

    /**
     * Mark messages as read
     */
    private fun markMessagesAsRead(conversationId: String) {
        val currentUserId = _uiState.value.currentUserId ?: return
        viewModelScope.launch {
            // Note: In a real-time system, this is idempotent. The repository handles Firestore updates.
            messagingRepository.markMessagesAsRead(conversationId, currentUserId)
        }
    }

    /**
     * Clear error message
     */
    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    /**
     * Create conversation with another user
     */
    fun createConversationWithUser(otherUserId: String, rideId: String? = null) {
        val currentUserId = _uiState.value.currentUserId ?: return

        _uiState.value = _uiState.value.copy(isLoading = true, error = null)

        viewModelScope.launch {
            val result = messagingRepository.createOrGetConversation(
                user1Id = currentUserId,
                user2Id = otherUserId,
                rideId = rideId
            )

            when (result) {
                is MessagingResult.Success<*> -> {
                    val conversation = result.data as Conversation
                    loadConversation(conversation.id) // This triggers the main flows in init{}
                }
                is MessagingResult.Error -> {
                    _uiState.update { it.copy(error = result.message, isLoading = false) }
                }
                else -> {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    /**
     * Check if message is from current user
     */
    fun isMessageFromCurrentUser(message: MessageWithSender): Boolean {
        return message.senderId == _uiState.value.currentUserId
    }

    /**
     * Format message timestamp
     */
    fun formatMessageTime(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - timestamp

        return when {
            diff < 60_000 -> "Just now"
            diff < 3600_000 -> "${diff / 60_000}m ago"
            diff < 86400_000 -> "${diff / 3600_000}h ago"
            else -> {
                val date = java.util.Date(timestamp)
                java.text.SimpleDateFormat("MMM dd, HH:mm", java.util.Locale.getDefault()).format(date)
            }
        }
    }
}
