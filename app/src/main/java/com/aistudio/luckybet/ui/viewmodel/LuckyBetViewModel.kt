package com.aistudio.luckybet.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.luckybet.data.firebase.LuckyBetRepository
import com.aistudio.luckybet.data.model.AviatorHistoryItem
import com.aistudio.luckybet.data.model.AviatorHourlyMood
import com.aistudio.luckybet.data.model.AviatorTheme
import com.aistudio.luckybet.data.model.BetStatus
import com.aistudio.luckybet.data.model.FootballMatch
import com.aistudio.luckybet.data.model.GamePhase
import com.aistudio.luckybet.data.model.PendingDeposit
import com.aistudio.luckybet.data.model.PlacedSportsBet
import com.aistudio.luckybet.data.model.PlayerBetConfig
import com.aistudio.luckybet.data.model.SimulatedPlayer
import com.aistudio.luckybet.data.model.SlipSelection
import com.aistudio.luckybet.data.model.StkPromptStatus
import com.aistudio.luckybet.data.model.StkPushPromptState
import com.aistudio.luckybet.data.model.TransactionType
import com.aistudio.luckybet.data.model.UserAccount
import com.aistudio.luckybet.data.model.WalletTransaction
import com.aistudio.luckybet.data.model.WithdrawalOtpChallenge
import com.aistudio.luckybet.data.network.LiveFootballClient
import com.aistudio.luckybet.data.network.MpesaDarajaClient
import com.aistudio.luckybet.data.util.ProvablyFair
import com.aistudio.luckybet.ui.components.aviator.MyFlightRecord
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.pow
import kotlin.random.Random

data class LuckyBetUiState(
    val activeTab: String = "aviator",
    val theme: AviatorTheme = AviatorTheme.CLASSIC_RED,
    val isMuted: Boolean = false,
    val user: UserAccount = UserAccount(
        phoneNumber = "",
        username = "LuckyPlayer",
        balance = 100.0
    ),
    val transactions: List<WalletTransaction> = emptyList(),
    // Cloud Auth & Admin State
    val isVerifiedAdmin: Boolean = false,
    val currentUserEmail: String = "",
    val adminStatusMessage: String? = null,
    val databaseError: String? = null,
    // Aviator
    val phase: GamePhase = GamePhase.WAITING,
    val currentMultiplier: Double = 1.0,
    val countdown: Float = 5.0f,
    val roundNumber: Long = 8429,
    val history: List<AviatorHistoryItem> = emptyList(),
    val hourlyMood: AviatorHourlyMood = AviatorHourlyMood.FAIR,
    val isAutoMood: Boolean = true,
    val minutesToShift: Int = 45,
    val rtpRate: Double = 0.97,
    val bet1: PlayerBetConfig = PlayerBetConfig(amount = 50.0, autoCashoutMultiplier = 2.0),
    val bet2: PlayerBetConfig = PlayerBetConfig(amount = 50.0, autoCashoutMultiplier = 3.0),
    val simPlayers: List<SimulatedPlayer> = emptyList(),
    val myFlightHistory: List<MyFlightRecord> = emptyList(),
    // Real-time Sports
    val matches: List<FootballMatch> = emptyList(),
    val matchesLastUpdatedMillis: Long = 0L,
    val isRefreshingMatches: Boolean = false,
    val isLiveFeedConnected: Boolean = false,
    val activeSlip: List<SlipSelection> = emptyList(),
    val placedSportsBets: List<PlacedSportsBet> = emptyList(),
    // Direct Paybill STK Push & Mandatory 2FA Withdrawal OTP
    val stkPrompt: StkPushPromptState? = null,
    val withdrawalOtpChallenge: WithdrawalOtpChallenge? = null,
    val latestSmsBanner: String? = null,
    // Admin & Modals
    val registeredUsers: List<UserAccount> = emptyList(),
    val pendingDeposits: List<PendingDeposit> = emptyList(),
    val isCashierOpen: Boolean = false,
    val cashierInitialTab: String = "deposit",
    val isReferralOpen: Boolean = false,
    val isAdminOpen: Boolean = false,
    val isRulesOpen: Boolean = false,
    val isAccountOpen: Boolean = false
)

class LuckyBetViewModel(
    private val repository: LuckyBetRepository,
    private val currentUserId: String,
    private val currentUserEmail: String,
    private val currentUserDisplayName: String?
) : ViewModel() {

    private val isAdmin = repository.isCurrentUserVerifiedAdmin()

    private val _uiState = MutableStateFlow(
        LuckyBetUiState(
            isVerifiedAdmin = isAdmin,
            currentUserEmail = currentUserEmail,
            user = UserAccount(
                phoneNumber = "",
                username = currentUserDisplayName?.takeIf { it.isNotBlank() }
                    ?: currentUserEmail.substringBefore("@").ifBlank { "LuckyPlayer" },
                balance = 100.0,
                uid = currentUserId,
                email = currentUserEmail,
                role = if (isAdmin) "ADMIN" else "USER"
            )
        )
    )
    val uiState: StateFlow<LuckyBetUiState> = _uiState.asStateFlow()

    private var flightJob: Job? = null
    private var sportsPollingJob: Job? = null
    private var stkTimerJob: Job? = null
    private var otpTimerJob: Job? = null
    private var smsBannerJob: Job? = null
    private var forcedMultiplier: Double? = null
    private var lastForcedConfigTimestamp: Long = 0L

    init {
        initInitialData()
        initializeCloudSession()
        startAviatorGameLoop()
        startRealtimeSportsPolling()
        startHourlyMoodWatcher()
    }

    private fun initInitialData() {
        val initialHistory = listOf(
            AviatorHistoryItem("h1", 8421, 2.45, System.currentTimeMillis() - 40000, "a4f89b12c8e3...4b1"),
            AviatorHistoryItem("h2", 8422, 1.18, System.currentTimeMillis() - 35000, "c901bc430e7...88a"),
            AviatorHistoryItem("h3", 8423, 14.82, System.currentTimeMillis() - 30000, "7e289f41b2...91d"),
            AviatorHistoryItem("h4", 8424, 3.12, System.currentTimeMillis() - 25000, "3d8102a9cf...33b"),
            AviatorHistoryItem("h5", 8425, 1.05, System.currentTimeMillis() - 20000, "e992b810fa...71c"),
            AviatorHistoryItem("h6", 8426, 5.64, System.currentTimeMillis() - 15000, "210acbf941...55e"),
            AviatorHistoryItem("h7", 8427, 1.88, System.currentTimeMillis() - 10000, "88bfe4301a...99f"),
            AviatorHistoryItem("h8", 8428, 22.40, System.currentTimeMillis() - 5000, "5561a09cb1...22c")
        )

        _uiState.update {
            it.copy(
                history = initialHistory,
                hourlyMood = ProvablyFair.getCurrentHourMood(),
                minutesToShift = ProvablyFair.getMinutesToShift()
            )
        }
    }

    private fun initializeCloudSession() {
        viewModelScope.launch {
            val profileResult = repository.ensureUserProfile(
                email = currentUserEmail,
                displayName = currentUserDisplayName
            )
            profileResult.onSuccess { account ->
                _uiState.update { it.copy(user = account, databaseError = null) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(databaseError = err.localizedMessage ?: "Failed to load cloud profile.")
                }
            }
        }

        // Observe own cloud profile
        viewModelScope.launch {
            repository.observeOwnProfile(currentUserId)
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    _uiState.update {
                        it.copy(databaseError = fsError?.localizedMessage ?: error.localizedMessage ?: "Profile sync error")
                    }
                }
                .collect { account ->
                    if (account != null) {
                        _uiState.update { it.copy(user = account) }
                    }
                }
        }

        // Observe own immutable transaction ledger
        viewModelScope.launch {
            repository.observeOwnTransactions(currentUserId)
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    _uiState.update {
                        it.copy(databaseError = fsError?.localizedMessage ?: error.localizedMessage ?: "Ledger sync error")
                    }
                }
                .collect { txs ->
                    _uiState.update { it.copy(transactions = txs) }
                }
        }

        // Observe pending deposits (admin sees all users; players see their own)
        viewModelScope.launch {
            repository.observePendingDeposits(currentUserId, isAdmin)
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    _uiState.update {
                        it.copy(
                            adminStatusMessage = if (isAdmin) {
                                "Deposit queue error: ${fsError?.localizedMessage ?: error.localizedMessage}"
                            } else null
                        )
                    }
                }
                .collect { deps ->
                    _uiState.update { it.copy(pendingDeposits = deps) }
                }
        }

        // Observe global game config (RTP, Mood, Forced Flight)
        viewModelScope.launch {
            repository.observeGameConfig(currentUserId)
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                }
                .collect { cfg ->
                    if (cfg != null) {
                        val mood = runCatching { AviatorHourlyMood.valueOf(cfg.hourlyMood) }
                            .getOrDefault(AviatorHourlyMood.FAIR)
                        val updatedAtMs = cfg.updatedAt?.toDate()?.time ?: 0L
                        if (cfg.forcedMultiplier != null && cfg.forcedMultiplier > 1.0 && updatedAtMs > lastForcedConfigTimestamp) {
                            lastForcedConfigTimestamp = updatedAtMs
                            forcedMultiplier = cfg.forcedMultiplier
                        }
                        _uiState.update {
                            it.copy(
                                rtpRate = cfg.rtpRate.coerceIn(0.85, 0.99),
                                hourlyMood = mood,
                                isAutoMood = cfg.autoMood
                            )
                        }
                    }
                }
        }

        // Admin-only: observe ALL registered users in real time
        if (isAdmin) {
            viewModelScope.launch {
                repository.observeAllUsers()
                    .catch { error ->
                        val fsError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (fsError == null && error is CancellationException) throw error
                        _uiState.update {
                            it.copy(
                                adminStatusMessage = "User directory error: ${fsError?.localizedMessage ?: error.localizedMessage}"
                            )
                        }
                    }
                    .collect { users ->
                        _uiState.update { it.copy(registeredUsers = users) }
                    }
            }
        }
    }

    // =========================================================================
    // REAL-TIME FOOTBALL SCOREBOARD POLLING (ESPN Live Feeds)
    // =========================================================================
    private fun startRealtimeSportsPolling() {
        sportsPollingJob?.cancel()
        sportsPollingJob = viewModelScope.launch {
            while (isActive) {
                fetchMatchesNow()
                delay(20_000L)
            }
        }
    }

    fun refreshLiveMatches() {
        if (_uiState.value.isRefreshingMatches) return
        viewModelScope.launch {
            fetchMatchesNow()
        }
    }

    private suspend fun fetchMatchesNow() {
        _uiState.update { it.copy(isRefreshingMatches = true) }
        try {
            val snapshot = LiveFootballClient.fetchLiveMatchesSnapshot()
            _uiState.update {
                it.copy(
                    matches = snapshot.matches,
                    matchesLastUpdatedMillis = snapshot.fetchedAtMillis,
                    isLiveFeedConnected = snapshot.isLiveFeedConnected,
                    isRefreshingMatches = false
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _uiState.update {
                it.copy(
                    isRefreshingMatches = false,
                    isLiveFeedConnected = false
                )
            }
        }
    }

    private fun generateSimPlayers(): List<SimulatedPlayer> {
        val names = listOf(
            "mwangi_254", "chebet_pro", "otieno_fly", "kip_ace", "wafula_9",
            "lucy_win", "kamau_pilot", "nyambura_k", "hassan_fast", "brian_jet",
            "mercy_sky", "victor_c", "wambui_vip", "omondi_gold", "dennis_ke"
        )
        val betOptions = listOf(20.0, 50.0, 100.0, 200.0, 500.0)

        return names.mapIndexed { idx, name ->
            val bet = betOptions.random()
            val target = Math.round((1.1 + Random.nextDouble() * 8.5) * 100.0) / 100.0
            SimulatedPlayer(
                id = "sim-$idx-${System.currentTimeMillis()}",
                username = name,
                betAmount = bet,
                targetCashout = target
            )
        }
    }

    private fun startAviatorGameLoop() {
        flightJob?.cancel()
        flightJob = viewModelScope.launch {
            while (isActive) {
                _uiState.update {
                    it.copy(
                        phase = GamePhase.WAITING,
                        currentMultiplier = 1.0,
                        simPlayers = generateSimPlayers()
                    )
                }

                val waitStart = System.currentTimeMillis()
                val waitDuration = 5000L
                while (System.currentTimeMillis() - waitStart < waitDuration) {
                    val remaining = max(0f, (waitDuration - (System.currentTimeMillis() - waitStart)) / 1000f)
                    _uiState.update { it.copy(countdown = remaining) }
                    delay(50)
                }

                val newRound = _uiState.value.roundNumber + 1
                val consumedForced = forcedMultiplier
                val targetCrash = consumedForced ?: run {
                    val (mult, _) = ProvablyFair.generateCrashPoint(
                        _uiState.value.rtpRate,
                        if (_uiState.value.isAutoMood) _uiState.value.hourlyMood else null
                    )
                    mult
                }
                forcedMultiplier = null
                if (consumedForced != null && isAdmin) {
                    val st = _uiState.value
                    viewModelScope.launch {
                        repository.adminUpdateGameConfig(
                            rtpRate = st.rtpRate,
                            hourlyMood = st.hourlyMood,
                            autoMood = st.isAutoMood,
                            forcedMultiplier = null
                        )
                    }
                }

                val seedHash = ProvablyFair.sha256("round_${newRound}_mult_${targetCrash}_${System.currentTimeMillis()}")

                _uiState.update {
                    it.copy(
                        phase = GamePhase.FLYING,
                        countdown = 0f,
                        roundNumber = newRound,
                        currentMultiplier = 1.0
                    )
                }

                val flightStart = System.currentTimeMillis()
                var currentMult = 1.0

                while (currentMult < targetCrash && isActive) {
                    val elapsedSec = (System.currentTimeMillis() - flightStart) / 1000.0
                    currentMult = max(1.0, 1.0 + 0.08 * elapsedSec + 0.048 * elapsedSec.pow(2.0))
                    if (currentMult >= targetCrash) currentMult = targetCrash

                    val updatedMult = currentMult
                    var autoWin1: Double? = null
                    var autoWin2: Double? = null

                    _uiState.update { state ->
                        var b1 = state.bet1
                        var newBal = state.user.balance
                        if (b1.isPlaced && !b1.hasCashedOut && b1.autoCashoutEnabled && updatedMult >= b1.autoCashoutMultiplier) {
                            val win = b1.amount * b1.autoCashoutMultiplier
                            b1 = b1.copy(hasCashedOut = true, cashoutMultiplier = b1.autoCashoutMultiplier, winAmount = win)
                            newBal += win
                            autoWin1 = win
                        }

                        var b2 = state.bet2
                        if (b2.isPlaced && !b2.hasCashedOut && b2.autoCashoutEnabled && updatedMult >= b2.autoCashoutMultiplier) {
                            val win = b2.amount * b2.autoCashoutMultiplier
                            b2 = b2.copy(hasCashedOut = true, cashoutMultiplier = b2.autoCashoutMultiplier, winAmount = win)
                            newBal += win
                            autoWin2 = win
                        }

                        val updatedSim = state.simPlayers.map { p ->
                            if (!p.cashedOut && updatedMult >= p.targetCashout) {
                                p.copy(cashedOut = true, cashedOutMultiplier = p.targetCashout, winAmount = p.betAmount * p.targetCashout)
                            } else p
                        }

                        state.copy(
                            user = state.user.copy(balance = newBal),
                            currentMultiplier = updatedMult,
                            bet1 = b1,
                            bet2 = b2,
                            simPlayers = updatedSim
                        )
                    }

                    autoWin1?.let { w ->
                        val usr = _uiState.value.user
                        persistUserBalance(usr)
                        recordTx(TransactionType.AVIATOR_WIN, w, "Auto Cashout #1", usr.balance)
                    }
                    autoWin2?.let { w ->
                        val usr = _uiState.value.user
                        persistUserBalance(usr)
                        recordTx(TransactionType.AVIATOR_WIN, w, "Auto Cashout #2", usr.balance)
                    }

                    if (currentMult >= targetCrash) break
                    delay(30)
                }

                _uiState.update { state ->
                    val historyItem = AviatorHistoryItem(
                        id = "round-$newRound-${System.currentTimeMillis()}",
                        roundNumber = newRound,
                        multiplier = targetCrash,
                        timestamp = System.currentTimeMillis(),
                        hash = seedHash
                    )

                    val myRecs = state.myFlightHistory.toMutableList()
                    val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                    if (state.bet1.isPlaced) {
                        myRecs.add(
                            0,
                            MyFlightRecord(
                                round = newRound,
                                bet = state.bet1.amount,
                                mult = if (state.bet1.hasCashedOut) state.bet1.cashoutMultiplier else 0.0,
                                win = if (state.bet1.hasCashedOut) state.bet1.winAmount else 0.0,
                                date = timeStr
                            )
                        )
                    }

                    state.copy(
                        phase = GamePhase.CRASHED,
                        currentMultiplier = targetCrash,
                        history = listOf(historyItem) + state.history.take(39),
                        myFlightHistory = myRecs.take(20)
                    )
                }

                delay(2800)

                _uiState.update { state ->
                    state.copy(
                        bet1 = state.bet1.copy(isPlaced = false, hasCashedOut = false, cashoutMultiplier = 0.0, winAmount = 0.0),
                        bet2 = state.bet2.copy(isPlaced = false, hasCashedOut = false, cashoutMultiplier = 0.0, winAmount = 0.0)
                    )
                }
            }
        }
    }

    private fun startHourlyMoodWatcher() {
        viewModelScope.launch {
            while (isActive) {
                delay(15000)
                if (_uiState.value.isAutoMood) {
                    _uiState.update {
                        it.copy(
                            hourlyMood = ProvablyFair.getCurrentHourMood(),
                            minutesToShift = ProvablyFair.getMinutesToShift()
                        )
                    }
                }
            }
        }
    }

    private fun guardNotBanned(): Boolean {
        if (_uiState.value.user.banned) {
            showSmsBanner("Your account is suspended by an administrator.")
            return false
        }
        return true
    }

    // =========================================================================
    // DIRECT PAYBILL M-PESA USSD STK PUSH
    // =========================================================================
    fun triggerStkPush(amount: Double, rawPhone: String) {
        if (!guardNotBanned()) return
        val parsed = MpesaDarajaClient.formatKenyanPhone(rawPhone.ifBlank { _uiState.value.user.phoneNumber })
        if (!parsed.isValid) return

        val reqId = "stk-${System.currentTimeMillis()}"
        val paybill = MpesaDarajaClient.getConfiguredPaybill()
        val accountRef = MpesaDarajaClient.getConfiguredPaybillAccount()

        val initialPrompt = StkPushPromptState(
            requestId = reqId,
            phoneNumber = parsed.localDisplay,
            internationalPhone = parsed.international,
            amount = amount,
            paybill = paybill,
            accountReference = accountRef,
            secondsRemaining = 45,
            status = StkPromptStatus.PENDING_PIN,
            darajaStatusNote = "Direct Paybill $paybill USSD Prompt Active"
        )

        _uiState.update { it.copy(stkPrompt = initialPrompt) }

        viewModelScope.launch {
            val darajaRes = MpesaDarajaClient.dispatchStkPush(parsed.localDisplay, amount, accountRef)
            _uiState.update { state ->
                val cur = state.stkPrompt ?: return@update state
                if (cur.requestId != reqId) return@update state
                state.copy(
                    stkPrompt = cur.copy(
                        paybill = darajaRes.shortcode,
                        accountReference = darajaRes.paybillAccount,
                        liveDarajaSent = darajaRes.liveNetworkDispatched,
                        darajaStatusNote = darajaRes.statusMessage
                    )
                )
            }
        }

        stkTimerJob?.cancel()
        stkTimerJob = viewModelScope.launch {
            for (sec in 44 downTo 0) {
                delay(1000)
                val cur = _uiState.value.stkPrompt ?: break
                if (cur.requestId != reqId || cur.status != StkPromptStatus.PENDING_PIN) break
                if (sec == 0) {
                    _uiState.update { it.copy(stkPrompt = cur.copy(secondsRemaining = 0, status = StkPromptStatus.TIMEOUT)) }
                    delay(1800)
                    _uiState.update { state ->
                        if (state.stkPrompt?.requestId == reqId) state.copy(stkPrompt = null) else state
                    }
                } else {
                    _uiState.update { it.copy(stkPrompt = cur.copy(secondsRemaining = sec)) }
                }
            }
        }
    }

    fun submitStkPin(pin: String) {
        val cur = _uiState.value.stkPrompt ?: return
        if (pin.length < 4 || !guardNotBanned()) return

        stkTimerJob?.cancel()
        _uiState.update { it.copy(stkPrompt = cur.copy(status = StkPromptStatus.PROCESSING)) }

        viewModelScope.launch {
            delay(650)
            val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ"
            val randLetters = (1..4).map { chars.random() }.joinToString("")
            val txRef = "QK$randLetters${(100000..999999).random()}"

            val user = _uiState.value.user
            var updatedBal = user.balance + cur.amount
            val updatedTotalDep = user.totalDepositedDemo + cur.amount
            var refEarned = user.referralBonusEarned

            val depBalAfter = updatedBal
            if (!user.referredBy.isNullOrBlank()) {
                updatedBal += 20.0
                refEarned += 20.0
            }

            val updatedUser = user.copy(
                phoneNumber = user.phoneNumber.ifBlank { cur.phoneNumber },
                balance = updatedBal,
                totalDepositedDemo = updatedTotalDep,
                referralBonusEarned = refEarned
            )

            _uiState.update { state ->
                state.copy(
                    user = updatedUser,
                    stkPrompt = cur.copy(status = StkPromptStatus.ACCEPTED, txRef = txRef)
                )
            }

            persistUserBalance(updatedUser)
            recordTx(
                TransactionType.DEPOSIT_DEMO,
                cur.amount,
                "M-PESA Paybill ${cur.paybill} Deposit ($txRef)",
                depBalAfter
            )
            if (!user.referredBy.isNullOrBlank()) {
                recordTx(
                    TransactionType.REFERRAL_BONUS,
                    20.0,
                    "Referral Deposit Bonus (+20 KES)",
                    updatedBal
                )
            }

            showSmsBanner(
                "$txRef Confirmed. Ksh%.2f sent directly to Paybill %s (Acc: %s). New Wallet Balance: KES %.2f".format(
                    cur.amount,
                    cur.paybill,
                    cur.accountReference,
                    updatedBal
                )
            )

            delay(1300)
            _uiState.update { it.copy(stkPrompt = null) }
        }
    }

    fun cancelStkPrompt() {
        stkTimerJob?.cancel()
        _uiState.update { it.copy(stkPrompt = null) }
    }

    // =========================================================================
    // MANDATORY 2FA SMS OTP STEP FOR ALL WITHDRAWALS
    // =========================================================================
    fun initiateWithdrawalWith2FA(amount: Double, destinationPhone: String) {
        if (!guardNotBanned()) return
        val user = _uiState.value.user
        if (amount < 100.0 || amount > user.balance || user.totalDepositedDemo < 100.0) return

        val registeredPhone = user.phoneNumber.ifBlank { destinationPhone }
        val otpCode = (100000..999999).random().toString()
        val challengeId = "otp-${System.currentTimeMillis()}"

        val challenge = WithdrawalOtpChallenge(
            challengeId = challengeId,
            registeredPhone = registeredPhone,
            destinationPhone = destinationPhone,
            amount = amount,
            expectedCode = otpCode,
            secondsRemaining = 300,
            resendCooldown = 30,
            attemptsRemaining = 5,
            liveSmsDispatched = false
        )

        _uiState.update { it.copy(withdrawalOtpChallenge = challenge) }

        viewModelScope.launch {
            val sentLive = MpesaDarajaClient.dispatchWithdrawalSmsOtp(registeredPhone, amount, otpCode)
            _uiState.update { state ->
                val cur = state.withdrawalOtpChallenge ?: return@update state
                if (cur.challengeId != challengeId) return@update state
                state.copy(withdrawalOtpChallenge = cur.copy(liveSmsDispatched = sentLive))
            }
            if (!sentLive) {
                showSmsBanner("SMS to $registeredPhone: Your Lucky Bet 2FA withdrawal code is $otpCode (KES %.0f)".format(amount))
            }
        }

        startOtpCountdown(challengeId)
    }

    fun resendWithdrawalOtp() {
        val cur = _uiState.value.withdrawalOtpChallenge ?: return
        if (cur.resendCooldown > 0) return
        initiateWithdrawalWith2FA(cur.amount, cur.destinationPhone)
    }

    private fun startOtpCountdown(challengeId: String) {
        otpTimerJob?.cancel()
        otpTimerJob = viewModelScope.launch {
            while (isActive) {
                delay(1000)
                val cur = _uiState.value.withdrawalOtpChallenge ?: break
                if (cur.challengeId != challengeId) break
                val nextSec = (cur.secondsRemaining - 1).coerceAtLeast(0)
                val nextCool = (cur.resendCooldown - 1).coerceAtLeast(0)
                val expiredErr = if (nextSec == 0) "Code expired. Tap Resend SMS Code to receive a new 2FA code." else cur.errorMessage
                _uiState.update {
                    it.copy(
                        withdrawalOtpChallenge = cur.copy(
                            secondsRemaining = nextSec,
                            resendCooldown = nextCool,
                            errorMessage = expiredErr
                        )
                    )
                }
                if (nextSec == 0) break
            }
        }
    }

    fun verifyWithdrawalOtp(enteredCode: String) {
        val cur = _uiState.value.withdrawalOtpChallenge ?: return
        val clean = enteredCode.filter { it.isDigit() }

        if (cur.secondsRemaining <= 0) {
            _uiState.update {
                it.copy(withdrawalOtpChallenge = cur.copy(errorMessage = "Verification code expired. Please resend SMS code."))
            }
            return
        }

        if (clean != cur.expectedCode) {
            val left = (cur.attemptsRemaining - 1).coerceAtLeast(0)
            if (left == 0) {
                otpTimerJob?.cancel()
                _uiState.update { it.copy(withdrawalOtpChallenge = null) }
                showSmsBanner("Withdrawal cancelled: Too many incorrect 2FA attempts.")
            } else {
                _uiState.update {
                    it.copy(
                        withdrawalOtpChallenge = cur.copy(
                            attemptsRemaining = left,
                            errorMessage = "Incorrect 2FA SMS code. $left attempts remaining."
                        )
                    )
                }
            }
            return
        }

        otpTimerJob?.cancel()
        val user = _uiState.value.user
        if (cur.amount > user.balance) {
            _uiState.update { it.copy(withdrawalOtpChallenge = null) }
            return
        }

        val ref = "WD" + (100000..999999).random()
        val newBal = max(0.0, user.balance - cur.amount)
        val updatedUser = user.copy(
            balance = newBal,
            totalWithdrawnDemo = user.totalWithdrawnDemo + cur.amount
        )

        _uiState.update {
            it.copy(
                user = updatedUser,
                withdrawalOtpChallenge = null,
                isCashierOpen = false
            )
        }

        persistUserBalance(updatedUser)
        recordTx(
            TransactionType.WITHDRAW_DEMO,
            -cur.amount,
            "M-PESA Payout to ${cur.destinationPhone} (2FA Verified • #$ref)",
            newBal
        )

        showSmsBanner(
            "#$ref Confirmed. KES %.2f withdrawn (2FA Verified) to M-PESA %s. Remaining Balance: KES %.2f".format(
                cur.amount,
                cur.destinationPhone,
                newBal
            )
        )
    }

    fun cancelWithdrawalOtp() {
        otpTimerJob?.cancel()
        _uiState.update { it.copy(withdrawalOtpChallenge = null) }
    }

    fun dismissSmsBanner() {
        smsBannerJob?.cancel()
        _uiState.update { it.copy(latestSmsBanner = null) }
    }

    fun dismissDatabaseError() {
        _uiState.update { it.copy(databaseError = null) }
    }

    private fun showSmsBanner(msg: String) {
        smsBannerJob?.cancel()
        _uiState.update { it.copy(latestSmsBanner = msg) }
        smsBannerJob = viewModelScope.launch {
            delay(7000)
            _uiState.update { state ->
                if (state.latestSmsBanner == msg) state.copy(latestSmsBanner = null) else state
            }
        }
    }

    // =========================================================================
    // STANDARD ACTIONS
    // =========================================================================
    fun setActiveTab(tab: String) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setTheme(theme: AviatorTheme) {
        _uiState.update { it.copy(theme = theme) }
    }

    fun toggleMute() {
        _uiState.update { it.copy(isMuted = !it.isMuted) }
    }

    fun placeBet1(amount: Double, autoCashout: Boolean, autoMult: Double) {
        if (!guardNotBanned()) return
        val user = _uiState.value.user
        if (amount > user.balance) return
        val newBal = user.balance - amount
        val updatedUser = user.copy(balance = newBal)
        _uiState.update {
            it.copy(
                user = updatedUser,
                bet1 = it.bet1.copy(
                    amount = amount,
                    autoCashoutEnabled = autoCashout,
                    autoCashoutMultiplier = autoMult,
                    isPlaced = true,
                    hasCashedOut = false,
                    cashoutMultiplier = 0.0,
                    winAmount = 0.0
                )
            )
        }
        persistUserBalance(updatedUser)
        recordTx(TransactionType.AVIATOR_BET, -amount, "Aviator Bet #1 (%.0f KES)".format(amount), newBal)
    }

    fun cancelBet1() {
        val b = _uiState.value.bet1
        val user = _uiState.value.user
        val newBal = user.balance + b.amount
        val updatedUser = user.copy(balance = newBal)
        _uiState.update {
            it.copy(
                user = updatedUser,
                bet1 = it.bet1.copy(isPlaced = false)
            )
        }
        persistUserBalance(updatedUser)
        recordTx(TransactionType.BONUS, b.amount, "Aviator Bet #1 Refund", newBal)
    }

    fun cashoutBet1() {
        val b = _uiState.value.bet1
        val mult = _uiState.value.currentMultiplier
        val win = b.amount * mult
        val user = _uiState.value.user
        val newBal = user.balance + win
        val updatedUser = user.copy(balance = newBal)
        _uiState.update {
            it.copy(
                user = updatedUser,
                bet1 = b.copy(hasCashedOut = true, cashoutMultiplier = mult, winAmount = win)
            )
        }
        persistUserBalance(updatedUser)
        recordTx(TransactionType.AVIATOR_WIN, win, "Aviator Win @ %.2fx".format(mult), newBal)
    }

    fun placeBet2(amount: Double, autoCashout: Boolean, autoMult: Double) {
        if (!guardNotBanned()) return
        val user = _uiState.value.user
        if (amount > user.balance) return
        val newBal = user.balance - amount
        val updatedUser = user.copy(balance = newBal)
        _uiState.update {
            it.copy(
                user = updatedUser,
                bet2 = it.bet2.copy(
                    amount = amount,
                    autoCashoutEnabled = autoCashout,
                    autoCashoutMultiplier = autoMult,
                    isPlaced = true,
                    hasCashedOut = false,
                    cashoutMultiplier = 0.0,
                    winAmount = 0.0
                )
            )
        }
        persistUserBalance(updatedUser)
        recordTx(TransactionType.AVIATOR_BET, -amount, "Aviator Bet #2 (%.0f KES)".format(amount), newBal)
    }

    fun cancelBet2() {
        val b = _uiState.value.bet2
        val user = _uiState.value.user
        val newBal = user.balance + b.amount
        val updatedUser = user.copy(balance = newBal)
        _uiState.update {
            it.copy(
                user = updatedUser,
                bet2 = it.bet2.copy(isPlaced = false)
            )
        }
        persistUserBalance(updatedUser)
        recordTx(TransactionType.BONUS, b.amount, "Aviator Bet #2 Refund", newBal)
    }

    fun cashoutBet2() {
        val b = _uiState.value.bet2
        val mult = _uiState.value.currentMultiplier
        val win = b.amount * mult
        val user = _uiState.value.user
        val newBal = user.balance + win
        val updatedUser = user.copy(balance = newBal)
        _uiState.update {
            it.copy(
                user = updatedUser,
                bet2 = b.copy(hasCashedOut = true, cashoutMultiplier = mult, winAmount = win)
            )
        }
        persistUserBalance(updatedUser)
        recordTx(TransactionType.AVIATOR_WIN, win, "Aviator Win @ %.2fx".format(mult), newBal)
    }

    // SPORTS SLIP
    fun toggleSlipSelection(selection: SlipSelection) {
        _uiState.update { state ->
            val exists = state.activeSlip.any { it.matchId == selection.matchId && it.marketName == selection.marketName }
            val newSlip = if (exists) {
                state.activeSlip.filterNot { it.matchId == selection.matchId && it.marketName == selection.marketName }
            } else {
                state.activeSlip + selection
            }
            state.copy(activeSlip = newSlip)
        }
    }

    fun removeSlipSelection(matchId: String, marketName: String) {
        _uiState.update { state ->
            state.copy(activeSlip = state.activeSlip.filterNot { it.matchId == matchId && it.marketName == marketName })
        }
    }

    fun clearSlip() {
        _uiState.update { it.copy(activeSlip = emptyList()) }
    }

    fun placeSportsBet(stake: Double, totalOdds: Double, bonusPct: Int, potentialWin: Double) {
        if (!guardNotBanned()) return
        val user = _uiState.value.user
        if (stake > user.balance || _uiState.value.activeSlip.isEmpty()) return
        val newBal = user.balance - stake
        val updatedUser = user.copy(balance = newBal)
        val legCount = _uiState.value.activeSlip.size

        val bet = PlacedSportsBet(
            id = "sp-${System.currentTimeMillis()}",
            timestamp = System.currentTimeMillis(),
            selections = _uiState.value.activeSlip,
            stake = stake,
            totalOdds = totalOdds,
            bonusPercentage = bonusPct,
            potentialWin = potentialWin,
            status = BetStatus.PENDING
        )

        _uiState.update {
            it.copy(
                user = updatedUser,
                activeSlip = emptyList(),
                placedSportsBets = listOf(bet) + it.placedSportsBets
            )
        }
        persistUserBalance(updatedUser)
        recordTx(TransactionType.SPORTS_BET, -stake, "Sports Bet ($legCount Legs)", newBal)
    }

    // =========================================================================
    // MANUAL PAYBILL DEPOSIT & CLOUD ADMIN AUTHORITIES
    // =========================================================================
    fun requestDeposit(amount: Double, code: String) {
        if (!guardNotBanned()) return
        val user = _uiState.value.user
        viewModelScope.launch {
            val res = repository.submitPendingDeposit(
                username = user.username,
                phoneNumber = user.phoneNumber.ifBlank { "0700000000" },
                amount = amount,
                code = code
            )
            res.onSuccess {
                recordTx(TransactionType.PENDING_DEPOSIT, amount, "Manual Paybill ($code - Pending)", user.balance)
                showSmsBanner("Deposit request $code (KES %.0f) submitted for admin approval.".format(amount))
            }.onFailure { err ->
                showSmsBanner("Failed to submit deposit: ${err.localizedMessage ?: "Try again."}")
            }
        }
    }

    fun approveDeposit(deposit: PendingDeposit) {
        if (!isAdmin) return
        val target = _uiState.value.registeredUsers.find { it.uid == deposit.userId }
        viewModelScope.launch {
            _uiState.update { it.copy(adminStatusMessage = "Approving ${deposit.code}...") }
            val res = repository.adminApproveDeposit(deposit, target)
            _uiState.update {
                it.copy(
                    adminStatusMessage = res.fold(
                        onSuccess = { "Approved KES %.0f for ${deposit.username} (${deposit.code}).".format(deposit.amount) },
                        onFailure = { err -> "Approve failed: ${err.localizedMessage}" }
                    )
                )
            }
        }
    }

    fun rejectDeposit(id: String) {
        if (!isAdmin) return
        viewModelScope.launch {
            val res = repository.adminRejectDeposit(id)
            _uiState.update {
                it.copy(
                    adminStatusMessage = res.fold(
                        onSuccess = { "Deposit request rejected." },
                        onFailure = { err -> "Reject failed: ${err.localizedMessage}" }
                    )
                )
            }
        }
    }

    fun adminAddFunds(targetUser: UserAccount, amount: Double) {
        if (!isAdmin || targetUser.uid.isBlank()) return
        val nextBal = max(0.0, targetUser.balance + amount)
        val label = if (amount >= 0) "Admin Credit (+%.0f KES)".format(amount) else "Admin Deduction (%.0f KES)".format(amount)
        viewModelScope.launch {
            val res = repository.adminAdjustUserBalance(
                targetUid = targetUser.uid,
                newBalance = nextBal,
                deltaAmount = amount,
                description = label
            )
            _uiState.update {
                it.copy(
                    adminStatusMessage = res.fold(
                        onSuccess = { "${targetUser.username}: $label -> KES %.2f".format(nextBal) },
                        onFailure = { err -> "Balance update failed: ${err.localizedMessage}" }
                    )
                )
            }
        }
    }

    fun adminToggleBanUser(targetUser: UserAccount, banned: Boolean) {
        if (!isAdmin || targetUser.uid.isBlank()) return
        viewModelScope.launch {
            val res = repository.adminSetUserBanned(targetUser.uid, banned)
            _uiState.update {
                it.copy(
                    adminStatusMessage = res.fold(
                        onSuccess = {
                            if (banned) "${targetUser.username} has been banned."
                            else "${targetUser.username} has been unbanned."
                        },
                        onFailure = { err -> "Ban toggle failed: ${err.localizedMessage}" }
                    )
                )
            }
        }
    }

    fun adminToggleRoleUser(targetUser: UserAccount, role: String) {
        if (!isAdmin || targetUser.uid.isBlank()) return
        viewModelScope.launch {
            val res = repository.adminSetUserRole(targetUser.uid, role)
            _uiState.update {
                it.copy(
                    adminStatusMessage = res.fold(
                        onSuccess = { "${targetUser.username} role set to $role." },
                        onFailure = { err -> "Role update failed: ${err.localizedMessage}" }
                    )
                )
            }
        }
    }

    fun adminDeleteUser(targetUser: UserAccount) {
        if (!isAdmin || targetUser.uid.isBlank()) return
        viewModelScope.launch {
            val res = repository.adminDeleteUser(targetUser.uid)
            _uiState.update {
                it.copy(
                    adminStatusMessage = res.fold(
                        onSuccess = { "Deleted user ${targetUser.username}." },
                        onFailure = { err -> "Delete failed: ${err.localizedMessage}" }
                    )
                )
            }
        }
    }

    fun applyReferralCode(code: String) {
        val updatedUser = _uiState.value.user.copy(referredBy = code)
        _uiState.update { it.copy(user = updatedUser) }
        persistUserBalance(updatedUser)
    }

    fun updateRtp(rate: Double) {
        _uiState.update { it.copy(rtpRate = rate) }
        if (isAdmin) {
            val st = _uiState.value
            viewModelScope.launch {
                val res = repository.adminUpdateGameConfig(
                    rtpRate = rate,
                    hourlyMood = st.hourlyMood,
                    autoMood = st.isAutoMood
                )
                if (res.isFailure) {
                    _uiState.update {
                        it.copy(adminStatusMessage = "Failed to sync RTP: ${res.exceptionOrNull()?.localizedMessage}")
                    }
                }
            }
        }
    }

    fun triggerSpecialFlight(mult: Double) {
        forcedMultiplier = mult
        if (isAdmin) {
            val st = _uiState.value
            viewModelScope.launch {
                val res = repository.adminUpdateGameConfig(
                    rtpRate = st.rtpRate,
                    hourlyMood = st.hourlyMood,
                    autoMood = st.isAutoMood,
                    forcedMultiplier = mult
                )
                _uiState.update {
                    it.copy(
                        adminStatusMessage = res.fold(
                            onSuccess = { "Scheduled ${mult.toInt()}x next flight globally." },
                            onFailure = { err -> "Failed to schedule flight: ${err.localizedMessage}" }
                        )
                    )
                }
            }
        }
    }

    fun resetBalances() {
        if (!isAdmin) return
        val users = _uiState.value.registeredUsers
        viewModelScope.launch {
            val res = repository.adminResetAllUserBalances(users, 100.0)
            _uiState.update {
                it.copy(
                    adminStatusMessage = res.fold(
                        onSuccess = { "Reset ${users.size} user wallets to 100 KES." },
                        onFailure = { err -> "Reset failed: ${err.localizedMessage}" }
                    )
                )
            }
        }
    }

    fun updateUser(user: UserAccount) {
        val merged = user.copy(
            uid = _uiState.value.user.uid,
            email = _uiState.value.user.email,
            banned = _uiState.value.user.banned,
            role = _uiState.value.user.role
        )
        _uiState.update { it.copy(user = merged) }
        persistUserBalance(merged)
    }

    fun setHourlyMood(mood: AviatorHourlyMood) {
        _uiState.update { it.copy(isAutoMood = false, hourlyMood = mood) }
        if (isAdmin) {
            val st = _uiState.value
            viewModelScope.launch {
                repository.adminUpdateGameConfig(
                    rtpRate = st.rtpRate,
                    hourlyMood = mood,
                    autoMood = false
                )
            }
        }
    }

    fun setAutoMood(auto: Boolean) {
        val mood = if (auto) ProvablyFair.getCurrentHourMood() else _uiState.value.hourlyMood
        _uiState.update { it.copy(isAutoMood = auto, hourlyMood = mood) }
        if (isAdmin) {
            val st = _uiState.value
            viewModelScope.launch {
                repository.adminUpdateGameConfig(
                    rtpRate = st.rtpRate,
                    hourlyMood = mood,
                    autoMood = auto
                )
            }
        }
    }

    fun setCashierOpen(open: Boolean, tab: String = "deposit") {
        _uiState.update { it.copy(isCashierOpen = open, cashierInitialTab = tab) }
    }

    fun setReferralOpen(open: Boolean) {
        _uiState.update { it.copy(isReferralOpen = open) }
    }

    fun setAdminOpen(open: Boolean) {
        _uiState.update { it.copy(isAdminOpen = open, adminStatusMessage = null) }
    }

    fun setRulesOpen(open: Boolean) {
        _uiState.update { it.copy(isRulesOpen = open) }
    }

    fun setAccountOpen(open: Boolean) {
        _uiState.update { it.copy(isAccountOpen = open) }
    }

    private fun persistUserBalance(user: UserAccount) {
        viewModelScope.launch {
            val res = repository.updateOwnProfileAndBalance(user)
            if (res.isFailure) {
                _uiState.update {
                    it.copy(databaseError = res.exceptionOrNull()?.localizedMessage ?: "Failed to sync wallet")
                }
            }
        }
    }

    private fun recordTx(type: TransactionType, amount: Double, desc: String, newBal: Double) {
        val tx = WalletTransaction(
            id = "tx-${System.currentTimeMillis()}-${(100..999).random()}",
            type = type,
            amount = amount,
            balanceAfter = newBal,
            description = desc,
            timestamp = System.currentTimeMillis()
        )
        _uiState.update { it.copy(transactions = listOf(tx) + it.transactions.take(49)) }
        viewModelScope.launch {
            repository.recordTransaction(
                targetUid = currentUserId,
                type = type,
                amount = amount,
                balanceAfter = newBal,
                description = desc
            )
        }
    }
}
