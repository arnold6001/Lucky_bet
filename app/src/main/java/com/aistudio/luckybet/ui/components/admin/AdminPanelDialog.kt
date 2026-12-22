package com.aistudio.luckybet.ui.components.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.aistudio.luckybet.data.firebase.PRIMARY_ADMIN_EMAIL
import com.aistudio.luckybet.data.model.AviatorHourlyMood
import com.aistudio.luckybet.data.model.DepositStatus
import com.aistudio.luckybet.data.model.PendingDeposit
import com.aistudio.luckybet.data.model.UserAccount
import com.aistudio.luckybet.ui.theme.AccentAmber
import com.aistudio.luckybet.ui.theme.PrimaryRed
import com.aistudio.luckybet.ui.theme.SuccessGreen

@Composable
fun AdminPanelDialog(
    isOpen: Boolean,
    isVerifiedAdmin: Boolean,
    currentUserEmail: String,
    adminStatusMessage: String?,
    onClose: () -> Unit,
    registeredUsers: List<UserAccount>,
    pendingDeposits: List<PendingDeposit>,
    onApproveDeposit: (PendingDeposit) -> Unit,
    onRejectDeposit: (String) -> Unit,
    onAdminAddFundsToUser: (UserAccount, Double) -> Unit,
    onAdminToggleBanUser: (UserAccount, Boolean) -> Unit,
    onAdminToggleRoleUser: (UserAccount, String) -> Unit,
    onAdminDeleteUser: (UserAccount) -> Unit,
    rtpRate: Double,
    onUpdateRtp: (Double) -> Unit,
    onTriggerSpecialFlight: (Double) -> Unit,
    onResetBalances: () -> Unit,
    hourlyMood: AviatorHourlyMood,
    onSetMood: (AviatorHourlyMood) -> Unit,
    isAutoMood: Boolean,
    onToggleAutoMood: (Boolean) -> Unit
) {
    if (!isOpen) return

    var adminTab by remember { mutableStateOf("users") }
    var searchQuery by remember { mutableStateOf("") }
    var userToDelete by remember { mutableStateOf<UserAccount?>(null) }

    val pendingOnly = remember(pendingDeposits) {
        pendingDeposits.filter { it.status == DepositStatus.PENDING }
    }

    val filteredUsers = remember(registeredUsers, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) registeredUsers
        else registeredUsers.filter {
            it.username.lowercase().contains(q) ||
                it.email.lowercase().contains(q) ||
                it.phoneNumber.lowercase().contains(q)
        }
    }

    val totalPoolBalance = remember(registeredUsers) {
        registeredUsers.sumOf { it.balance }
    }

    Dialog(onDismissRequest = onClose) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 650.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0F1522))
                .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(18.dp))
                .padding(16.dp)
                .testTag("admin_panel_dialog")
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Default.AdminPanelSettings,
                        contentDescription = "Admin",
                        tint = AccentAmber,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Admin Control Panel",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                        Text(
                            text = if (isVerifiedAdmin) "Verified Admin • Cloud Database Live" else "Restricted Access",
                            fontSize = 10.sp,
                            color = if (isVerifiedAdmin) SuccessGreen else PrimaryRed,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("close_admin_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close admin panel", tint = Color(0xFF94A3B8))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (!isVerifiedAdmin) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF070A0F))
                        .border(1.dp, PrimaryRed.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Locked",
                        tint = PrimaryRed,
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Admin Authorization Required",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Cloud database admin privileges are strictly enforced by Firebase Security Rules. Sign in with the verified admin account ($PRIMARY_ADMIN_EMAIL) to view all users and manage balances, deposits, and game settings.\n\nSigned in as: ${currentUserEmail.ifBlank { "Unknown" }}",
                        fontSize = 11.sp,
                        color = Color(0xFFCBD5E1),
                        textAlign = TextAlign.Center,
                        lineHeight = 16.sp
                    )
                }
            } else {
                // KPI summary strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF070A0F))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("${registeredUsers.size}", fontSize = 15.sp, fontWeight = FontWeight.Black, color = AccentAmber)
                        Text("Users", fontSize = 9.sp, color = Color(0xFF94A3B8))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("${pendingOnly.size}", fontSize = 15.sp, fontWeight = FontWeight.Black, color = PrimaryRed)
                        Text("Pending", fontSize = 9.sp, color = Color(0xFF94A3B8))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1.4f)) {
                        Text("%.0f KES".format(totalPoolBalance), fontSize = 13.sp, fontWeight = FontWeight.Black, color = SuccessGreen)
                        Text("Total Wallet Pool", fontSize = 9.sp, color = Color(0xFF94A3B8))
                    }
                }

                adminStatusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SuccessGreen.copy(alpha = 0.14f))
                            .border(1.dp, SuccessGreen.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Text(msg, fontSize = 11.sp, color = SuccessGreen, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF070A0F))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    listOf(
                        Pair("users", "Users (${registeredUsers.size})"),
                        Pair("deposits", "Deposits (${pendingOnly.size})"),
                        Pair("flight", "Controls")
                    ).forEach { (t, label) ->
                        val isSel = adminTab == t
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSel) AccentAmber else Color.Transparent)
                                .clickable { adminTab = t }
                                .padding(vertical = 8.dp)
                                .testTag("admin_tab_$t"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                color = if (isSel) Color.Black else Color(0xFF94A3B8)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Tab 1: ALL Cloud Users Directory & Admin Authority Actions
                if (adminTab == "users") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search name, email, or phone...", fontSize = 11.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = AccentAmber,
                            unfocusedBorderColor = Color(0xFF1E293B)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_user_search_input")
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (filteredUsers.isEmpty()) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(120.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No users found in cloud database yet.",
                                        fontSize = 12.sp,
                                        color = Color(0xFF64748B)
                                    )
                                }
                            }
                        } else {
                            items(filteredUsers, key = { it.uid.ifBlank { it.email } }) { usr ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF070A0F))
                                        .border(
                                            1.dp,
                                            if (usr.banned) PrimaryRed.copy(alpha = 0.55f) else Color(0xFF1E293B),
                                            RoundedCornerShape(10.dp)
                                        )
                                        .padding(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = usr.username,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = Color.White
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(if (usr.role == "ADMIN") AccentAmber else Color(0xFF1E293B))
                                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                                ) {
                                                    Text(
                                                        text = usr.role,
                                                        fontSize = 8.sp,
                                                        fontWeight = FontWeight.Black,
                                                        color = if (usr.role == "ADMIN") Color.Black else Color(0xFFCBD5E1)
                                                    )
                                                }
                                                if (usr.banned) {
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .background(PrimaryRed)
                                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                                    ) {
                                                        Text("SUSPENDED", fontSize = 8.sp, fontWeight = FontWeight.Black, color = Color.White)
                                                    }
                                                }
                                            }
                                            Text(
                                                text = usr.email.ifBlank { usr.uid.take(12) },
                                                fontSize = 10.sp,
                                                color = Color(0xFF94A3B8)
                                            )
                                            Text(
                                                text = "Phone: ${usr.phoneNumber.ifBlank { "Not set" }} • Bal: %.2f KES".format(usr.balance),
                                                fontSize = 10.sp,
                                                color = SuccessGreen,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(6.dp))

                                    // Admin authority buttons per user
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(SuccessGreen.copy(alpha = 0.2f))
                                                .border(1.dp, SuccessGreen.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                                .clickable { onAdminAddFundsToUser(usr, 500.0) }
                                                .padding(vertical = 6.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("+500", fontSize = 10.sp, fontWeight = FontWeight.Black, color = SuccessGreen)
                                        }

                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0xFF1E293B))
                                                .clickable { onAdminAddFundsToUser(usr, -100.0) }
                                                .padding(vertical = 6.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("-100", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                        }

                                        Box(
                                            modifier = Modifier
                                                .weight(1.2f)
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (usr.banned) SuccessGreen else PrimaryRed.copy(alpha = 0.25f))
                                                .border(1.dp, if (usr.banned) SuccessGreen else PrimaryRed, RoundedCornerShape(6.dp))
                                                .clickable { onAdminToggleBanUser(usr, !usr.banned) }
                                                .padding(vertical = 6.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    imageVector = if (usr.banned) Icons.Default.CheckCircle else Icons.Default.Block,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Spacer(modifier = Modifier.width(3.dp))
                                                Text(
                                                    text = if (usr.banned) "Unban" else "Ban",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = Color.White
                                                )
                                            }
                                        }

                                        if (!usr.email.equals(PRIMARY_ADMIN_EMAIL, ignoreCase = true)) {
                                            Box(
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color(0xFF1E293B))
                                                    .clickable {
                                                        val nextRole = if (usr.role == "ADMIN") "USER" else "ADMIN"
                                                        onAdminToggleRoleUser(usr, nextRole)
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = if (usr.role == "ADMIN") "Demote" else "Role",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = AccentAmber
                                                )
                                            }

                                            IconButton(
                                                onClick = { userToDelete = usr },
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = "Delete user",
                                                    tint = PrimaryRed,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 2: Pending Manual Paybill Deposits Queue
                if (adminTab == "deposits") {
                    if (pendingOnly.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No pending deposits awaiting verification.",
                                fontSize = 12.sp,
                                color = Color(0xFF64748B)
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(280.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(pendingOnly, key = { it.id }) { dep ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF070A0F))
                                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(10.dp))
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = "${dep.username} (${dep.phoneNumber})",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        color = Color.White
                                    )
                                    Text(
                                        text = "M-PESA Ref: ${dep.code} • %.2f KES".format(dep.amount),
                                        fontSize = 11.sp,
                                        color = AccentAmber,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { onApproveDeposit(dep) },
                                            colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Text("Approve & Credit", fontSize = 11.sp, fontWeight = FontWeight.Black)
                                        }
                                        Button(
                                            onClick = { onRejectDeposit(dep.id) },
                                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryRed),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Text("Reject", fontSize = 11.sp, fontWeight = FontWeight.Black)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 3: Cloud-Synced Flight Controls
                if (adminTab == "flight") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        var currentRtp by remember(rtpRate) { mutableFloatStateOf(rtpRate.toFloat()) }
                        Text(
                            text = "Global RTP Rate: ${(currentRtp * 100).toInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Slider(
                            value = currentRtp,
                            onValueChange = { currentRtp = it },
                            onValueChangeFinished = { onUpdateRtp(currentRtp.toDouble()) },
                            valueRange = 0.85f..0.99f,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentAmber,
                                activeTrackColor = AccentAmber
                            )
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Auto Hourly Mood Cycle", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                            Switch(
                                checked = isAutoMood,
                                onCheckedChange = onToggleAutoMood,
                                colors = SwitchDefaults.colors(checkedThumbColor = AccentAmber)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AviatorHourlyMood.entries.forEach { mood ->
                                val selected = hourlyMood == mood
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) AccentAmber else Color(0xFF1E293B))
                                        .clickable { onSetMood(mood) }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = mood.name,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Black,
                                        color = if (selected) Color.Black else Color.White
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = "Trigger Special High Multiplier Flight:",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onTriggerSpecialFlight(50.0) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("50x Next Flight", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AccentAmber)
                            }

                            Button(
                                onClick = { onTriggerSpecialFlight(100.0) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("100x Next Flight", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = SuccessGreen)
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = onResetBalances,
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryRed),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text("Reset All Users to 100 KES", fontSize = 11.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
            }
        }
    }

    userToDelete?.let { usr ->
        AlertDialog(
            onDismissRequest = { userToDelete = null },
            containerColor = Color(0xFF0F1522),
            title = { Text("Delete User Account?", color = Color.White, fontWeight = FontWeight.Black) },
            text = {
                Text(
                    "Remove ${usr.username} (${usr.email}) from the cloud database? This action cannot be undone.",
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAdminDeleteUser(usr)
                        userToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryRed)
                ) {
                    Text("Delete", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { userToDelete = null }) {
                    Text("Cancel", color = Color(0xFF94A3B8))
                }
            }
        )
    }
}
