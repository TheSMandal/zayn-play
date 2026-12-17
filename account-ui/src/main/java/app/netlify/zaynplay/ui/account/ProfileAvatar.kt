package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The account avatar: the saved profile photo when there is one,
 * otherwise the name's initial. One conic ring, content fills the
 * whole inner circle (v2.1.52 exact layout). Kept when the
 * sub-profiles screens were removed (v2.1.86) — Settings and the
 * login screen still show the account picture.
 */
@Composable
fun ProfileAvatar(
    pal: AccountPalette,
    name: String,
    avatar: String,
    photo: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, photo) {
        value = withContext(Dispatchers.Default) {
            try {
                if (photo.isBlank()) {
                    null
                } else {
                    val base64 = if (photo.contains(",")) {
                        photo.substringAfter(",")
                    } else {
                        photo
                    }
                    if (base64.isBlank()) {
                        null
                    } else {
                        val bytes = android.util.Base64.decode(
                            base64, android.util.Base64.DEFAULT,
                        )
                        android.graphics.BitmapFactory.decodeByteArray(
                            bytes, 0, bytes.size,
                        )
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
    val bmp = bitmap
    Box(
        modifier = modifier.size(size).clip(CircleShape)
            .background(if (isSystemInDarkTheme()) Color(0xFFC9C9CF) else Color(0xFF55555C), CircleShape)
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize().clip(CircleShape)
                    .background(pal.gradientCardBrush(), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name.trim().firstOrNull()?.uppercase() ?: "Z",
                    style = pal.gradientHeadingStyle(
                        (size.value * 0.42f).sp, FontWeight.ExtraBold,
                    ),
                )
            }
        }
    }
}
