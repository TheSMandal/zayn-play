package app.netlify.zaynplay.ui.account

import app.netlify.zaynplay.ui.home.ZaynDirection

import app.netlify.zaynplay.ui.home.ZaynI18n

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.StateFlow

/**
 * (v2.7.1 ban popup) The non-dismissible banned-account overlay.
 * Plain (NOT @Composable) entry point mirroring AccountUiHost —
 * :app never invokes a composable. MainActivity owns the state
 * (persisted banned record + the 15 s /me/status poll) and the
 * two actions; this file only draws.
 *
 * There is deliberately NO close/dismiss button: the only ways
 * out are the admin unbanning the account ("Check again" then
 * re-polls immediately, and the poll also runs on its own) or
 * the token expiring, which MainActivity handles by returning
 * to Login. Back is swallowed in MainActivity; touches are
 * consumed by the root Box so nothing underneath can be tapped.
 */
data class BannedUiState(
    val visible: Boolean = false,
    val name: String = "",
    val email: String = "",
    val checking: Boolean = false,
)

object BannedUiHost {
    fun attach(
        composeView: ComposeView,
        state: StateFlow<BannedUiState>,
        onCheckAgain: () -> Unit,
        onRequestUnban: () -> Unit,
    ) {
        composeView.setContent {
            ZaynDirection { BannedScreen(state, onCheckAgain, onRequestUnban) }
        }
    }
}

@Composable
fun BannedScreen(
    stateFlow: StateFlow<BannedUiState>,
    onCheckAgain: () -> Unit,
    onRequestUnban: () -> Unit,
) {
    val state by stateFlow.collectAsState()
    if (!state.visible) return
    val pal = if (isSystemInDarkTheme()) AccountDarkPalette else AccountLightPalette
    val name = state.name.trim()
    val dearEn = if (name.isNotBlank()) name else "user"
    val dearBn = if (name.isNotBlank()) name else "গ্রাহক"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.gradientBgBrush())
            // Consume every touch: nothing under the overlay is
            // tappable while the account is banned.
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
                    .padding(horizontal = 24.dp, vertical = 30.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // The preview TV logo, same artwork as login /
                    // splash / update (v2.7.0).
                    AccountGradientLogo(pal, 104.dp)
                    Spacer(Modifier.height(18.dp))
                    // Ban badge: a plain "!" disc in the grey theme's
                    // strongest neutral — readable in both modes.
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (pal.dark) Color.White else Color(0xFF1A1A1A)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "!",
                            color = if (pal.dark) Color(0xFF1A1A1A) else Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "You are banned",
                        color = pal.text,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                    )
                    if (name.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(pal.gradientChipBrush(), RoundedCornerShape(999.dp))
                                .border(1.dp, pal.border, RoundedCornerShape(999.dp))
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                        ) {
                            Text(
                                name,
                                color = pal.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "Dear $dearEn, the admin has banned your account. " +
                            "You can no longer use Zayn Play with this account. " +
                            "If you believe this is a mistake, please request an " +
                            "unban below — the admin will review your request. " +
                            "After the admin unbans you, tap “Check again”.",
                        color = pal.muted,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(pal.border),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "প্রিয় $dearBn, অ্যাডমিন আপনার অ্যাকাউন্টটি ব্যান করেছেন। " +
                            "এই অ্যাকাউন্ট দিয়ে আপনি আর Zayn Play ব্যবহার করতে পারবেন না। " +
                            "আপনার মনে হলে এটি ভুল হয়েছে, নিচে আনব্যানের অনুরোধ পাঠান — " +
                            "অ্যাডমিন আপনার অনুরোধ যাচাই করবেন। অ্যাডমিন আনব্যান করার পর " +
                            "“আবার যাচাই করুন”-এ ট্যাপ করুন।",
                        color = pal.muted,
                        fontSize = 15.sp,
                        lineHeight = 23.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    AccountPrimaryButton(
                        pal,
                        text = if (state.checking) {
                            "Checking… / যাচাই হচ্ছে…"
                        } else {
                            "Check again / আবার যাচাই করুন"
                        },
                        enabled = !state.checking,
                        onClick = onCheckAgain,
                    )
                    Spacer(Modifier.height(12.dp))
                    AccountSecondaryButton(
                        pal,
                        text = ZaynI18n.t("Request unban", "আনব্যানের অনুরোধ"),
                        onClick = onRequestUnban,
                    )
                }
            }
        }
    }
}
