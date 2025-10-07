package com.app.ridelink.data.repository

import com.app.ridelink.data.model.Ride
import com.app.ridelink.data.model.RideSearchFilters
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RideRepository @Inject constructor(
    private val firestore: FirebaseFirestore
) {
    private val ridesCollection = firestore.collection("rides")

    suspend fun createRide(
        driverId: String,
        title: String,
        description: String?,
        originAddress: String,
        destinationAddress: String,
        destinationState: String,
        departureTime: Long,
        availableSeats: Int,
        pricePerSeat: Double,
        vehicleType: String = "Car",
        vehicleModel: String? = null,
        vehiclePlateNumber: String? = null,
        petsAllowed: Boolean = false,
        smokingAllowed: Boolean = false,
        recurringDays: String = ""
    ): Result<String> {
        return try {
            val ride = Ride(
                driverId = driverId,
                title = title,
                description = description,
                originAddress = originAddress,
                destinationAddress = destinationAddress,
                destinationState = destinationState,
                departureTime = departureTime,
                availableSeats = availableSeats,
                pricePerSeat = pricePerSeat,
                vehicleType = vehicleType,
                vehicleModel = vehicleModel,
                vehiclePlateNumber = vehiclePlateNumber,
                petsAllowed = petsAllowed,
                smokingAllowed = smokingAllowed,
                recurringDays = recurringDays
            )

            val docRef = ridesCollection.add(ride).await()
            docRef.update("id", docRef.id).await()

            Result.success(docRef.id)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun getAvailableRidesFlow(): Flow<List<Ride>> = callbackFlow {
        val query = ridesCollection
            .whereEqualTo("isActive", true)
            .whereGreaterThanOrEqualTo("departureTime", System.currentTimeMillis())

        val listener = query.addSnapshotListener { snapshot, e ->
            if (e != null) {
                trySend(emptyList())
                return@addSnapshotListener
            }
            val rides = snapshot?.toObjects(Ride::class.java) ?: emptyList()
            trySend(rides)
        }

        awaitClose { listener.remove() }
    }

    fun searchRidesFlow(filters: RideSearchFilters): Flow<List<Ride>> = callbackFlow {
        var query = ridesCollection
            .whereEqualTo("isActive", true)
            .whereGreaterThanOrEqualTo("departureTime", filters.departureDate ?: System.currentTimeMillis())

        if (!filters.originAddress.isNullOrBlank()) {
            query = query.whereEqualTo("originAddress", filters.originAddress)
        }
        if (!filters.destinationAddress.isNullOrBlank()) {
            query = query.whereEqualTo("destinationAddress", filters.destinationAddress)
        }
        if (filters.maxPrice != null) {
            query = query.whereLessThanOrEqualTo("pricePerSeat", filters.maxPrice)
        }
        if (filters.petsAllowed == true) {
            query = query.whereEqualTo("petsAllowed", true)
        }
        if (!filters.vehicleType.isNullOrBlank()) {
            query = query.whereEqualTo("vehicleType", filters.vehicleType)
        }

        val listener = query.addSnapshotListener { snapshot, e ->
            if (e != null) {
                trySend(emptyList())
                return@addSnapshotListener
            }

            val allRides = snapshot?.toObjects(Ride::class.java) ?: emptyList()

            val filteredRides = allRides.filter { ride ->
                filters.minSeats == null || ride.availableSeats >= filters.minSeats
            }
            trySend(filteredRides)
        }

        awaitClose { listener.remove() }
    }

    fun getRidesByDriverFlow(driverId: String): Flow<List<Ride>> = callbackFlow {
        val query = ridesCollection
            .whereEqualTo("driverId", driverId)
            .whereEqualTo("isActive", true)

        val listener = query.addSnapshotListener { snapshot, e ->
            if (e != null) {
                trySend(emptyList())
                return@addSnapshotListener
            }
            val rides = snapshot?.toObjects(Ride::class.java) ?: emptyList()
            trySend(rides)
        }

        awaitClose { listener.remove() }
    }

    fun getRideByIdFlow(rideId: String): Flow<Ride?> = callbackFlow {
        val documentRef = ridesCollection.document(rideId)

        val listener = documentRef.addSnapshotListener { snapshot, e ->
            if (e != null) {
                trySend(null)
                return@addSnapshotListener
            }
            val ride = snapshot?.toObject(Ride::class.java)
            trySend(ride)
        }

        awaitClose { listener.remove() }
    }

    suspend fun updateRide(ride: Ride): Result<Unit> {
        return try {
            ridesCollection.document(ride.id).set(ride.copy(updatedAt = System.currentTimeMillis())).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun bookSeats(rideId: String, seatsBooked: Int): Result<Boolean> {
        return try {
            firestore.runTransaction { transaction ->
                val rideRef = ridesCollection.document(rideId)
                val snapshot = transaction.get(rideRef)
                val ride = snapshot.toObject(Ride::class.java)

                if (ride == null) {
                    throw Exception("Ride not found.")
                }

                val newAvailableSeats = ride.availableSeats - seatsBooked

                if (newAvailableSeats >= 0) {
                    transaction.update(rideRef, "availableSeats", newAvailableSeats)
                    transaction.update(rideRef, "updatedAt", System.currentTimeMillis())
                    true
                } else {
                    false
                }
            }.await().let { success ->
                if (success) Result.success(true) else Result.success(false)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun cancelRide(rideId: String): Result<Unit> {
        return try {
            ridesCollection.document(rideId).update(
                mapOf(
                    "isActive" to false,
                    "updatedAt" to System.currentTimeMillis()
                )
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteRide(rideId: String): Result<Unit> {
        return try {
            ridesCollection.document(rideId).delete().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}