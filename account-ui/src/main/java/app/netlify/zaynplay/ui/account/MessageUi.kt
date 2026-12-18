package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.StateFlow

/**
 * (v2.7.5 admin messages) Popup for a message the admin sent this
 * user, with a reply box — two-way conversation. MainActivity owns
 * the state (15 s poll of GET /me/messages, queue, mark-read and
 * reply calls); this file only draws, mirroring BannedUi.
 * Dismiss = "OK" (marks read server-side); replying also marks the
 * admin message read. Back is swallowed in MainActivity while
 * visible so the popup is never lost half-read.
 */
data class AdminMessageUiState(
    val visible: Boolean = false,
    val id: String = "",
    val title: String = "",
    val body: String = "",
    val sending: Boolean = false,
    val sentNote: Boolean = false,
)

object AdminMessageUiHost {
    fun attach(
        composeView: ComposeView,
        state: StateFlow<AdminMessageUiState>,
        onOk: () -> Unit,
        onReply: (String) -> Unit,
    ) {
        composeView.setContent {
            AdminMessageScreen(state, onOk, onReply)
        }
    }
}

@Composable
fun AdminMessageScreen(
    stateFlow: StateFlow<AdminMessageUiState>,
    onOk: () -> Unit,
    onReply: (String) -> Unit,
) {
    val state by stateFlow.collectAsState()
    if (!state.visible) return
    val pal = if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette
    var reply by remember(state.id) { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bg.copy(alpha = 0.72f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(pal.gradientCardBrush(), RoundedCornerShape(28.dp))
                    .border(1.dp, pal.border, RoundedCornerShape(28.dp))
                    .padding(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AccountGradientLogo(pal, 84.dp)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Message from Admin",
                        color = pal.muted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "অ্যাডমিনের মেসেজ",
                        color = pal.muted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    if (state.title.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            state.title,
                            color = pal.text,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        state.body,
                        color = pal.text,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(22.dp))
                    // Reply box
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(pal.gradientChipBrush(), RoundedCornerShape(18.dp))
                            .border(1.dp, pal.border, RoundedCornerShape(18.dp))
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        if (reply.isEmpty()) {
                            Text(
                                "Reply লিখুন… / Write a reply…",
                                color = pal.faint,
                                fontSize = 15.sp,
                            )
                        }
                        BasicTextField(
                            value = reply,
                            onValueChange = { if (it.length <= 2000) reply = it },
                            textStyle = TextStyle(
                                color = pal.text,
                                fontSize = 15.5.sp,
                                lineHeight = 22.sp,
                            ),
                            cursorBrush = SolidColor(pal.text),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (state.sentNote) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Reply পাঠানো হয়েছে ✓ / Reply sent ✓",
                            color = pal.green,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    AccountPrimaryButton(
                        pal,
                        text = if (state.sending) {
                            "পাঠানো হচ্ছে… / Sending…"
                        } else {
                            "Reply পাঠান / Send reply"
                        },
                        enabled = !state.sending && reply.isNotBlank(),
                        onClick = { onReply(reply.trim()) },
                    )
                    Spacer(Modifier.height(12.dp))
                    AccountSecondaryButton(
                        pal,
                        text = "ঠিক আছে / OK",
                        enabled = !state.sending,
                        onClick = onOk,
                    )
                }
            }
        }
    }
}
