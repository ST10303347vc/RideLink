package com.app.ridelink.data.model

import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.util.Date

@IgnoreExtraProperties
data class Message(
    val id: String = "",
    val conversationId: String = "",
    val senderId: String = "",
    val receiverId: String = "",
    val content: String = "",
    val messageType: MessageType = MessageType.TEXT,
    @ServerTimestamp
    val timestamp: Date? = null, // Use Date for Firestore timestamping
    val isRead: Boolean = false,
    val isDelivered: Boolean = false,
    val rideId: String? = null // Optional: link to specific ride for context
) {
    // Required no-argument constructor for Firestore deserialization
    constructor() : this("")
}

enum class MessageType {
    TEXT,
    LOCATION,
    RIDE_REQUEST,
    RIDE_ACCEPTED,
    RIDE_CANCELLED,
    RIDE_STATUS,
    PICKUP_ARRIVED,
    RIDE_STARTED,
    RIDE_COMPLETED
}

// Data class used for displaying messages (combines Message + Sender details)
data class MessageWithSender(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val receiverId: String,
    val content: String,
    val messageType: MessageType,
    val timestamp: Long, // Use Long for UI display logic (easier than Date)
    val isRead: Boolean,
    val isDelivered: Boolean,
    val rideId: String?,
    val senderName: String,
    val senderPhotoUrl: String?
)