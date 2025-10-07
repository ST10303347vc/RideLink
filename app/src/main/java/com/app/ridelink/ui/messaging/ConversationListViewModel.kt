package com.app.ridelink.ui.messaging

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.ridelink.data.model.ConversationWithParticipant
import com.app.ridelink.data.repository.MessagingRepository
import com.app.ridelink.auth.AuthenticationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ConversationListUiState(
    val conversations: List<ConversationWithParticipant> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val totalUnreadCount: Int = 0,
    val currentUserId: String? = null
)

@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val messagingRepository: MessagingRepository,
    private val authenticationManager: AuthenticationManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConversationListUiState())
    val uiState: StateFlow<ConversationListUiState> = _uiState.asStateFlow()

    init {
        // Set initial loading state
        _uiState.update { it.copy(isLoading = true) }

        // 1. Observe current user and load their conversations in real-time
        authenticationManager.currentUser
            .onEach { user ->
                // Update currentUserId and set loading state if a user is present
                _uiState.update { it.copy(currentUserId = user?.id, isLoading = user != null) }
            }
            .filterNotNull() // Only proceed when the user object is available
            .map { it.id } // Extract the user ID
            .flatMapLatest { userId ->
                // 2. Switch to the real-time conversation flow for the authenticated user
                messagingRepository.getConversationsForUser(userId) // Flow<List<ConversationWithParticipant>>
            }
            .onEach { conversations ->
                // 3. Process the new list of conversations on every real-time update
                val totalUnread = conversations.sumOf { it.unreadCount }
                _uiState.update { currentState ->
                    currentState.copy(
                        conversations = conversations,
                        totalUnreadCount = totalUnread,
                        isLoading = false, // Loading is complete once the first snapshot arrives
                        error = null
                    )
                }
            }
            .catch { e ->
                // 4. Handle any exceptions from the Firestore listener flow
                _uiState.update { it.copy(
                    error = e.message ?: "Real-time conversation update failed.",
                    isLoading = false
                ) }
            }
            .launchIn(viewModelScope)

        // NOTE: The previous loadConversations(userId) and loadUnreadCount(userId) logic
        // has been fully replaced by the continuous flow established above.
    }

    /**
     * Refresh conversations
     * This simply sets the loading state, relying on the active flow in `init` to push the latest data immediately.
     */
    fun refreshConversations() {
        if (_uiState.value.currentUserId != null) {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            // The active flow will automatically update the data in response to this change,
            // or simply push the cached snapshot immediately.
        }
    }

    /**
     * Clear error message
     */
    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    /**
     * Format conversation timestamp
     */
    fun formatConversationTime(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - timestamp

        return when {
            diff < 60_000 -> "Just now"
            diff < 3600_000 -> "${diff / 60_000}m"
            diff < 86400_000 -> "${diff / 3600_000}h"
            diff < 604800_000 -> "${diff / 86400_000}d"
            else -> {
                val date = java.util.Date(timestamp)
                java.text.SimpleDateFormat("MMM dd", java.util.Locale.getDefault()).format(date)
            }
        }
    }

    /**
     * Get conversation preview text
     */
    fun getConversationPreview(conversation: ConversationWithParticipant): String {
        return when {
            conversation.lastMessage.isNullOrBlank() -> "No messages yet"
            conversation.lastMessage.length > 50 ->
                "${conversation.lastMessage.take(50)}..."
            else -> conversation.lastMessage
        }
    }

    /**
     * Check if conversation has unread messages
     */
    fun hasUnreadMessages(conversation: ConversationWithParticipant): Boolean {
        return conversation.unreadCount > 0
    }

    /**
     * Get unread message count for conversation
     */
    fun getUnreadCount(conversation: ConversationWithParticipant): Int {
        return conversation.unreadCount
    }
}