package com.aistudio.luckybet.data.firebase

import androidx.annotation.Keep
import com.aistudio.luckybet.data.model.AviatorHourlyMood
import com.aistudio.luckybet.data.model.DepositStatus
import com.aistudio.luckybet.data.model.PendingDeposit
import com.aistudio.luckybet.data.model.TransactionType
import com.aistudio.luckybet.data.model.UserAccount
import com.aistudio.luckybet.data.model.WalletTransaction
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

const val PRIMARY_ADMIN_EMAIL = "arnoldkipruto193@gmail.com"

@Keep
@IgnoreExtraProperties
data class FirestoreUserDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val username: String = "",
    val phoneNumber: String = "",
    val balance: Double = 100.0,
    val totalDepositedDemo: Double = 0.0,
    val totalWithdrawnDemo: Double = 0.0,
    val referralCode: String = "",
    val referredBy: String? = null,
    val referralCount: Long = 0L,
    val referralBonusEarned: Double = 0.0,
    val banned: Boolean = false,
    val role: String = "USER",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toUserAccount(): UserAccount = UserAccount(
        uid = userId.ifBlank { id },
        email = email,
        phoneNumber = phoneNumber,
        username = username.ifBlank { "LuckyPlayer" },
        balance = balance,
        joinedAt = (createdAt ?: updatedAt ?: Timestamp.now()).toDate().time,
        initialBonusClaimed = true,
        totalDepositedDemo = totalDepositedDemo,
        totalWithdrawnDemo = totalWithdrawnDemo,
        referralCode = referralCode.ifBlank {
            "LUCKY-${phoneNumber.filter { it.isDigit() }.takeLast(4).ifEmpty { "2540" }}"
        },
        referredBy = referredBy,
        referralCount = referralCount.toInt(),
        referralBonusEarned = referralBonusEarned,
        banned = banned,
        role = role
    )
}

@Keep
@IgnoreExtraProperties
data class FirestoreTransactionDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val type: String = TransactionType.BONUS.name,
    val amount: Double = 0.0,
    val balanceAfter: Double = 0.0,
    val description: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toWalletTransaction(): WalletTransaction {
        val safeType = enumValues<TransactionType>().firstOrNull { it.name == type } ?: TransactionType.BONUS
        return WalletTransaction(
            id = id,
            type = safeType,
            amount = amount,
            balanceAfter = balanceAfter,
            description = description,
            timestamp = (createdAt ?: Timestamp.now()).toDate().time
        )
    }
}

@Keep
@IgnoreExtraProperties
data class FirestorePendingDepositDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val username: String = "",
    val phoneNumber: String = "",
    val amount: Double = 0.0,
    val code: String = "",
    val status: String = DepositStatus.PENDING.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toPendingDeposit(): PendingDeposit {
        val safeStatus = enumValues<DepositStatus>().firstOrNull { it.name == status } ?: DepositStatus.PENDING
        return PendingDeposit(
            id = id,
            userId = userId,
            phoneNumber = phoneNumber,
            username = username,
            amount = amount,
            code = code,
            timestamp = (createdAt ?: updatedAt ?: Timestamp.now()).toDate().time,
            status = safeStatus
        )
    }
}

@Keep
@IgnoreExtraProperties
data class FirestoreGameConfigDoc(
    @DocumentId val id: String = "",
    val rtpRate: Double = 0.97,
    val hourlyMood: String = AviatorHourlyMood.FAIR.name,
    val autoMood: Boolean = true,
    val forcedMultiplier: Double? = null,
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toMoodEnum(): AviatorHourlyMood =
        enumValues<AviatorHourlyMood>().firstOrNull { it.name == hourlyMood } ?: AviatorHourlyMood.FAIR
}
