package app.sela.android.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.components.selaGlowGlass
import app.sela.android.ui.theme.LocalSelaTokens

data class TogetherChatMsg(
    val sender: String,
    val text: String,
    val tsMs: Long,
)

data class TogetherUiState(
    val active: Boolean = false,
    val isHost: Boolean = false,
    val roomCode: String = "",
    val hostName: String = "",
    val address: String = "",
    val shareUrl: String = "",
    val listeners: List<String> = emptyList(),
    val messages: List<TogetherChatMsg> = emptyList(),
    val currentTitle: String? = null,
    val error: String? = null,
    val connecting: Boolean = false,
)

private val QUICK_REACTIONS: List<Triple<String, String, ImageVector>> = listOf(
    Triple(":flame:", "Fire", Icons.Rounded.LocalFireDepartment),
    Triple(":heart:", "Love", Icons.Rounded.Favorite),
    Triple(":note:", "Vibe", Icons.Rounded.MusicNote),
    Triple(":spark:", "Nice", Icons.Rounded.AutoAwesome),
    Triple(":headphones:", "Hi-Fi", Icons.Rounded.Headphones),
)

private fun reactionIconFor(text: String): ImageVector? {
    val clean = text.trim()
    return QUICK_REACTIONS.firstOrNull { it.first == clean }?.third
}

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenTogetherSheet(
    vm: SelaViewModel,
    isEn: Boolean,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by vm.togetherState.collectAsState()
    var createMode by remember { mutableStateOf(false) }
    var addressInput by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var chatInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF511131A),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(tokens.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Groups, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEn) "Listen Together" else "Dengar Bareng",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                    )
                    Text(
                        text = if (isEn) "Create or join a real-time room from anywhere" else "Buat atau gabung room musik real-time dari mana saja",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 12.sp,
                    )
                }
                if (state.active) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFF34D399).copy(alpha = 0.18f))
                            .border(1.dp, Color(0xFF34D399).copy(alpha = 0.45f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = state.roomCode,
                            color = Color(0xFF6EE7B7),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            state.error?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    text = err,
                    color = Color(0xFFFCA5A5),
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x28EF4444))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            if (!state.active) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(true to (if (isEn) "Create Room" else "Buat Room"), false to (if (isEn) "Join Room" else "Gabung Room")).forEach { (isCreate, label) ->
                        val selected = createMode == isCreate
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (selected) tokens.accent else Color.Transparent)
                                .selaClickable(pressedScale = 0.96f) { createMode = isCreate }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (selected) tokens.onAccent else Color.White.copy(alpha = 0.78f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                if (createMode) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it.take(32) },
                        label = { Text(if (isEn) "Host Display Name" else "Nama Tampilan Host") },
                        placeholder = { Text("Host Sela") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = if (isEn) {
                            "Your current song, play/pause, and timestamp sync automatically via Sela Cloud."
                        } else {
                            "Lagu, play/pause, dan detik pemutaranmu otomatis tersinkron ke semua teman lewat Sela Cloud."
                        },
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                    )
                    Button(
                        onClick = { vm.startTogetherHost(nameInput) },
                        enabled = !state.connecting,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accent,
                            contentColor = tokens.onAccent,
                        ),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        if (state.connecting) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = tokens.onAccent)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = if (state.connecting) {
                                if (isEn) "Creating Room…" else "Membuat Room…"
                            } else {
                                if (isEn) "Start Listen Together Room" else "Mulai Room Dengar Bareng"
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = { raw ->
                        val trimmed = raw.trim()
                        val joinWebMatch = Regex("/join/([A-Za-z0-9-]+)", RegexOption.IGNORE_CASE).find(trimmed)
                        val match = Regex("^sela-together://([^/]+)/([A-Za-z0-9-]+)$", RegexOption.IGNORE_CASE).matchEntire(trimmed)
                        when {
                            joinWebMatch != null -> {
                                addressInput = "https://sela-party.rifaldi0823666.workers.dev"
                                codeInput = joinWebMatch.groupValues[1].uppercase()
                            }
                            match != null -> {
                                addressInput = match.groupValues[1]
                                codeInput = match.groupValues[2].uppercase()
                            }
                            else -> addressInput = raw
                        }
                    },
                    label = { Text(if (isEn) "Invite Link (optional for cloud)" else "Link Undangan (opsional utk cloud)") },
                    placeholder = { Text("https://sela-party.rifaldi0823666.workers.dev/join/SELA-XXXX") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = codeInput,
                        onValueChange = { codeInput = it.uppercase() },
                        label = { Text(if (isEn) "Room Code" else "Kode Room") },
                        placeholder = { Text("SELA-XXXX") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it.take(32) },
                        label = { Text(if (isEn) "Your Name" else "Namamu") },
                        placeholder = { Text("Sela Mobile") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                }
                Button(
                    onClick = { vm.joinTogetherRoom(addressInput, codeInput, nameInput) },
                    enabled = !state.connecting && (addressInput.isNotBlank() || codeInput.isNotBlank()),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = tokens.onAccent,
                    ),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    if (state.connecting) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = tokens.onAccent)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = if (state.connecting) {
                            if (isEn) "Connecting…" else "Menghubungkan…"
                        } else {
                            if (isEn) "Join Listen Together Room" else "Gabung Room Dengar Bareng"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                }
                }
            } else {
                // Active Room View
                if (state.shareUrl.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.54f)
                                .selaClickable(pressedScale = 0.96f) {
                                    clipboard.setText(AnnotatedString(state.shareUrl))
                                    vm.showToast(if (isEn) "Invite link copied!" else "Link undangan disalin!")
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                                Text(if (isEn) "Copy Link" else "Salin Link", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .selaGlowGlass(shape = CircleShape, accentGlow = false, alpha = 0.54f)
                                .selaClickable(pressedScale = 0.96f) {
                                    val shareText = buildString {
                                        append("Dengar Bareng di Sela!\n")
                                        state.currentTitle?.takeIf { it.isNotBlank() }?.let { append("Sedang memutar: $it\n") }
                                        append("Kode Room: ${state.roomCode}\n")
                                        append(state.shareUrl)
                                    }
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, shareText)
                                    }
                                    runCatching { context.startActivity(Intent.createChooser(send, "Bagikan Room Sela")) }
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Text(if (isEn) "Share" else "Bagikan", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selaGlowGlass(shape = RoundedCornerShape(18.dp), accentGlow = true, alpha = 0.56f)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isEn) "Listeners (${state.listeners.size})" else "Pendengar (${state.listeners.size})",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = state.currentTitle ?: state.hostName,
                            color = tokens.accent,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(state.listeners) { listener ->
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.09f))
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF34D399)),
                                )
                                Text(listener, color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }

                // Quick Vector Reactions + Room Chat
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isEn) "Chat & Reactions" else "Obrolan & Reaksi",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QUICK_REACTIONS.forEach { (token, label, icon) ->
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .selaGlowGlass(shape = CircleShape, accentGlow = false, alpha = 0.56f)
                                    .selaClickable(pressedScale = 0.88f) { vm.sendTogetherChat(token) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp, max = 150.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.04f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.messages.isEmpty()) {
                        item {
                            Text(
                                text = if (isEn) "Send a reaction or message to the room." else "Kirim reaksi atau pesan ke teman di room ini.",
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 12.5.sp,
                            )
                        }
                    } else {
                        items(state.messages) { msg ->
                            val glyph = reactionIconFor(msg.text)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(msg.sender, color = tokens.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                if (glyph != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(tokens.accent.copy(alpha = 0.18f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(glyph, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(14.dp))
                                    }
                                } else {
                                    Text(msg.text, color = Color.White, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = chatInput,
                        onValueChange = { chatInput = it.take(180) },
                        placeholder = { Text(if (isEn) "Write a message…" else "Tulis pesan ke room…") },
                        singleLine = true,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val txt = chatInput.trim()
                            if (txt.isNotEmpty()) {
                                chatInput = ""
                                vm.sendTogetherChat(txt)
                            }
                        },
                        enabled = chatInput.isNotBlank(),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Kirim", tint = tokens.accent)
                    }
                }

                OutlinedButton(
                    onClick = { vm.leaveTogetherRoom() },
                    shape = CircleShape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFCA5A5)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (isEn) "Leave Room" else "Keluar Room", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
