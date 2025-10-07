package com.app.ridelink.data.model

import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.util.Date

@IgnoreExtraProperties
data class Ride(
    val id: String = "",
    val driverId: String = "",
    val title: String = "",
    val description: String? = null,
    val originAddress: String = "",
    val destinationAddress: String = "",
    val originLatitude: Double? = null,
    val originLongitude: Double? = null,
    val destinationLatitude: Double? = null,
    val destinationLongitude: Double? = null,
    val destinationState: String = "",
    val departureTime: Long = 0L,
    val availableSeats: Int = 0,
    val pricePerSeat: Double = 0.0,
    val vehicleType: String = "Car",
    val vehicleModel: String? = null,
    val vehiclePlateNumber: String? = null,
    val petsAllowed: Boolean = false,
    val smokingAllowed: Boolean = false,
    val recurringDays: String = "",
    val isActive: Boolean = true,
    @ServerTimestamp
    val createdAt: Date? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    constructor() : this(id = "")
}

data class RideWithDriver(
    val ride: Ride = Ride(),
    val driver: User = User(),
    val rating: Double = 0.0,
    val totalRides: Int = 0
)

enum class RecurringDay {
    MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY
}

data class RideSearchFilters(
    val originAddress: String? = null,
    val destinationAddress: String? = null,
    val departureDate: Long? = null,
    val maxPrice: Double? = null,
    val minSeats: Int? = null,
    val petsAllowed: Boolean? = null,
    val vehicleType: String? = null
)