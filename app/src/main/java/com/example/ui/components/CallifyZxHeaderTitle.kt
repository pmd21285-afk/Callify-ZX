package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CallifyEmerald
import com.example.ui.theme.CallifyEmeraldBright
import com.example.ui.theme.CallifyFontFamily
import com.example.ui.theme.TealAccent

/**
 * Pure typographic branding for CALLIFY ZX used in the Home TopAppBar.
 * Zero logos, zero icons, zero images, zero taglines — clean modern wordmark only.
 */
@Composable
fun CallifyZxHeaderTitle(
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onBackground
) {
    val zxBrush = Brush.linearGradient(
        colors = listOf(CallifyEmerald, CallifyEmeraldBright, TealAccent)
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
        modifier = modifier
    ) {
        Text(
            text = "CALLIFY",
            style = TextStyle(
                fontFamily = CallifyFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                letterSpacing = 2.6.sp,
                color = textColor
            ),
            maxLines = 1
        )
        Spacer(Modifier.width(7.dp))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "ZX",
                style = TextStyle(
                    fontFamily = CallifyFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 21.sp,
                    letterSpacing = 1.8.sp,
                    brush = zxBrush
                ),
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .width(26.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(zxBrush)
            )
        }
    }
}

/**
 * Pure typographic hero wordmark for Login, Registration, and Verification screens.
 * No logo, no icon, no image, no tagline — pure CALLIFY ZX display typography.
 */
@Composable
fun CallifyZxHeroWordmark(
    modifier: Modifier = Modifier,
    textColor: Color = Color.White
) {
    val accentBrush = Brush.linearGradient(
        colors = listOf(CallifyEmerald, CallifyEmeraldBright, TealAccent)
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Text(
            text = buildAnnotatedString {
                withStyle(
                    SpanStyle(
                        fontFamily = CallifyFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 34.sp,
                        letterSpacing = 5.sp,
                        color = textColor
                    )
                ) {
                    append("CALLIFY")
                }
                withStyle(
                    SpanStyle(
                        fontFamily = CallifyFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 34.sp,
                        letterSpacing = 3.sp,
                        brush = accentBrush
                    )
                ) {
                    append(" ZX")
                }
            },
            maxLines = 1
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width(76.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            CallifyEmerald,
                            TealAccent,
                            Color.Transparent
                        )
                    )
                )
        )
    }
}
