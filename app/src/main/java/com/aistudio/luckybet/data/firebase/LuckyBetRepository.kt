package com.aistudio.luckybet.data.firebase

import android.content.Context
import com.aistudio.luckybet.R
import com.aistudio.luckybet.data.model.AviatorHourlyMood
import com.aistudio.luckybet.data.model.DepositStatus
import com.aistudio.luckybet.data.model.PendingDeposit
import com.aistudio.luckybet.data.model.TransactionType
import com.aistudio.luckybet.data.model.UserAccount
import com.aistudio.luckybet.data.model.WalletTransaction
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class LuckyBetRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        }
        return uid
    }

    fun isCurrentUserVerifiedAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        return user.isEmailVerified && user.email.equals(PRIMARY_ADMIN_EMAIL, ignoreCase = true)
    }

    suspend fun ensureUserProfile(
        email: String,
        displayName: String?
    ): Result<UserAccount> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            if (snap.exists()) {
                val existing = snap.toObject(
                    FirestoreUserDoc::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                if (existing != null) {
                    return Result.success(existing.toUserAccount())
                }
            }

            val cleanName = displayName?.trim()?.take(60).takeUnless { it.isNullOrBlank() }
                ?: email.substringBefore("@").take(40).ifBlank { "LuckyPlayer" }
            val refSuffix = uid.filter { it.isLetterOrDigit() }.takeLast(4).uppercase().ifEmpty { "2540" }
            val payload = mapOf(
                "userId" to uid,
                "email" to email.trim().take(160),
                "username" to cleanName,
                "phoneNumber" to "",
                "balance" to 100.0,
                "totalDepositedDemo" to 0.0,
                "totalWithdrawnDemo" to 0.0,
                "referralCode" to "LUCKY-$refSuffix",
                "referralCount" to 0,
                "referralBonusEarned" to 0.0,
                "banned" to false,
                "role" to "USER",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()

            // Record initial 100 KES Welcome Bonus in immutable ledger
            recordTransactionInternal(
                targetUid = uid,
                type = TransactionType.BONUS,
                amount = 100.0,
                balanceAfter = 100.0,
                description = "Welcome Free Bonus (100 KES)"
            )

            val fresh = docRef.get().await()
                .toObject(FirestoreUserDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            Result.success(
                fresh?.toUserAccount() ?: UserAccount(
                    uid = uid,
                    email = email,
                    phoneNumber = "",
                    username = cleanName,
                    balance = 100.0,
                    referralCode = "LUCKY-$refSuffix"
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeOwnProfile(uid: String): Flow<UserAccount?> = flow {
        if (uid.isBlank()) return@flow
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        FirestoreUserDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )?.toUserAccount()
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeOwnTransactions(uid: String): Flow<List<WalletTransaction>> = flow {
        if (uid.isBlank()) return@flow
        val path = "users/$uid/transactions"
        emitAll(
            db.collection("users").document(uid).collection("transactions")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        FirestoreTransactionDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toWalletTransaction() }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeAllUsers(): Flow<List<UserAccount>> = flow {
        val currentUid = requireUserId()
        val path = "users"
        emitAll(
            db.collection("users")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        FirestoreUserDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toUserAccount() }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observePendingDeposits(uid: String, isAdmin: Boolean): Flow<List<PendingDeposit>> = flow {
        if (uid.isBlank()) return@flow
        val path = "pending_deposits"
        val query = if (isAdmin) {
            db.collection("pending_deposits")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
        } else {
            db.collection("pending_deposits")
                .whereEqualTo("userId", uid)
                .limit(50)
        }
        emitAll(
            query.snapshots()
                .map { snap ->
                    snap.toObjects(
                        FirestorePendingDepositDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                        .map { it.toPendingDeposit() }
                        .sortedByDescending { it.timestamp }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeGameConfig(uid: String): Flow<FirestoreGameConfigDoc?> = flow {
        if (uid.isBlank()) return@flow
        val path = "app_config/game"
        emitAll(
            db.collection("app_config").document("game")
                .snapshots()
                .map { snap ->
                    snap.toObject(
                        FirestoreGameConfigDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun updateOwnProfileAndBalance(user: UserAccount): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "users/$uid"
        return try {
            val updates = mutableMapOf<String, Any?>(
                "username" to user.username.trim().take(60).ifBlank { "LuckyPlayer" },
                "phoneNumber" to user.phoneNumber.trim().take(20),
                "balance" to user.balance.coerceIn(0.0, 100000000.0),
                "totalDepositedDemo" to user.totalDepositedDemo.coerceAtLeast(0.0),
                "totalWithdrawnDemo" to user.totalWithdrawnDemo.coerceAtLeast(0.0),
                "referredBy" to user.referredBy?.trim()?.take(40)?.takeIf { it.isNotBlank() },
                "referralCount" to user.referralCount.coerceAtLeast(0),
                "referralBonusEarned" to user.referralBonusEarned.coerceAtLeast(0.0),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            @Suppress("UNCHECKED_CAST")
            db.collection("users").document(uid).update(updates as Map<String, Any>).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun recordTransaction(
        targetUid: String,
        type: TransactionType,
        amount: Double,
        balanceAfter: Double,
        description: String
    ): Result<Unit> {
        val path = "users/$targetUid/transactions"
        return try {
            requireUserId()
            recordTransactionInternal(targetUid, type, amount, balanceAfter, description)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    private suspend fun recordTransactionInternal(
        targetUid: String,
        type: TransactionType,
        amount: Double,
        balanceAfter: Double,
        description: String
    ) {
        val txRef = db.collection("users").document(targetUid).collection("transactions").document()
        val payload = mapOf(
            "userId" to targetUid,
            "type" to type.name,
            "amount" to amount.coerceIn(-100000000.0, 100000000.0),
            "balanceAfter" to balanceAfter.coerceAtLeast(0.0),
            "description" to description.trim().take(200).ifBlank { type.name },
            "createdAt" to FieldValue.serverTimestamp()
        )
        txRef.set(payload).await()
    }

    suspend fun submitPendingDeposit(
        username: String,
        phoneNumber: String,
        amount: Double,
        code: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "pending_deposits"
        return try {
            val docRef = db.collection("pending_deposits").document()
            val payload = mapOf(
                "userId" to uid,
                "username" to username.trim().take(60).ifBlank { "LuckyPlayer" },
                "phoneNumber" to phoneNumber.trim().take(20).ifBlank { "0700000000" },
                "amount" to amount.coerceIn(1.0, 1000000.0),
                "code" to code.trim().take(40).ifBlank { "MANUAL" },
                "status" to DepositStatus.PENDING.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    // =========================================================================
    // ADMIN AUTHORITIES (Protected by verified Admin email in firestore.rules)
    // =========================================================================
    suspend fun adminApproveDeposit(deposit: PendingDeposit, targetUser: UserAccount?): Result<Unit> {
        val path = "pending_deposits/${deposit.id}"
        return try {
            requireUserId()
            // 1. Mark deposit as APPROVED
            db.collection("pending_deposits").document(deposit.id).update(
                mapOf(
                    "status" to DepositStatus.APPROVED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            // 2. Credit target user account balance + optional 20 KES referral bonus
            val userDocRef = db.collection("users").document(deposit.userId)
            val snap = userDocRef.get().await()
            val doc = snap.toObject(FirestoreUserDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            val currentBalance = doc?.balance ?: targetUser?.balance ?: 0.0
            val currentDeposited = doc?.totalDepositedDemo ?: targetUser?.totalDepositedDemo ?: 0.0
            val referredBy = doc?.referredBy ?: targetUser?.referredBy
            val currentRefEarned = doc?.referralBonusEarned ?: targetUser?.referralBonusEarned ?: 0.0

            var nextBalance = currentBalance + deposit.amount
            var nextRefEarned = currentRefEarned
            if (!referredBy.isNullOrBlank()) {
                nextBalance += 20.0
                nextRefEarned += 20.0
            }

            userDocRef.update(
                mapOf(
                    "balance" to nextBalance.coerceIn(0.0, 100000000.0),
                    "totalDepositedDemo" to (currentDeposited + deposit.amount),
                    "referralBonusEarned" to nextRefEarned,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            recordTransactionInternal(
                targetUid = deposit.userId,
                type = TransactionType.DEPOSIT_DEMO,
                amount = deposit.amount,
                balanceAfter = currentBalance + deposit.amount,
                description = "Admin Approved Paybill (${deposit.code})"
            )
            if (!referredBy.isNullOrBlank()) {
                recordTransactionInternal(
                    targetUid = deposit.userId,
                    type = TransactionType.REFERRAL_BONUS,
                    amount = 20.0,
                    balanceAfter = nextBalance,
                    description = "Referral Bonus (+20 KES)"
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminRejectDeposit(depositId: String): Result<Unit> {
        val path = "pending_deposits/$depositId"
        return try {
            requireUserId()
            db.collection("pending_deposits").document(depositId).update(
                mapOf(
                    "status" to DepositStatus.REJECTED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminAdjustUserBalance(
        targetUid: String,
        newBalance: Double,
        deltaAmount: Double,
        description: String
    ): Result<Unit> {
        val path = "users/$targetUid"
        return try {
            requireUserId()
            val clamped = newBalance.coerceIn(0.0, 100000000.0)
            db.collection("users").document(targetUid).update(
                mapOf(
                    "balance" to clamped,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            recordTransactionInternal(
                targetUid = targetUid,
                type = TransactionType.BONUS,
                amount = deltaAmount,
                balanceAfter = clamped,
                description = description.take(200)
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminSetUserBanned(targetUid: String, banned: Boolean): Result<Unit> {
        val path = "users/$targetUid"
        return try {
            requireUserId()
            db.collection("users").document(targetUid).update(
                mapOf(
                    "banned" to banned,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminSetUserRole(targetUid: String, role: String): Result<Unit> {
        val path = "users/$targetUid"
        return try {
            requireUserId()
            val safeRole = if (role.equals("ADMIN", ignoreCase = true)) "ADMIN" else "USER"
            db.collection("users").document(targetUid).update(
                mapOf(
                    "role" to safeRole,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminDeleteUser(targetUid: String): Result<Unit> {
        val path = "users/$targetUid"
        return try {
            requireUserId()
            db.collection("users").document(targetUid).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun adminResetAllUserBalances(users: List<UserAccount>, resetValue: Double = 100.0): Result<Unit> {
        val path = "users"
        return try {
            requireUserId()
            val batch = db.batch()
            users.forEach { usr ->
                if (usr.uid.isNotBlank()) {
                    val ref = db.collection("users").document(usr.uid)
                    batch.update(
                        ref,
                        mapOf(
                            "balance" to resetValue.coerceAtLeast(0.0),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun adminUpdateGameConfig(
        rtpRate: Double,
        hourlyMood: AviatorHourlyMood,
        autoMood: Boolean,
        forcedMultiplier: Double? = null
    ): Result<Unit> {
        val path = "app_config/game"
        return try {
            val user = auth.currentUser ?: throw IllegalStateException("Admin must be signed in.")
            val payload = mutableMapOf<String, Any?>(
                "rtpRate" to rtpRate.coerceIn(0.85, 0.99),
                "hourlyMood" to hourlyMood.name,
                "autoMood" to autoMood,
                "forcedMultiplier" to forcedMultiplier?.coerceIn(1.0, 500.0),
                "updatedBy" to (user.email ?: user.uid).take(160),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            @Suppress("UNCHECKED_CAST")
            db.collection("app_config").document("game").set(payload as Map<String, Any>).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }
}
