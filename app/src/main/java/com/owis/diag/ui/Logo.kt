package com.owis.diag.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.owis.diag.R

/** The brand cyan of the banner ("IS"); a touch deeper on a light background so it stays readable. */
val OwisCyan = Color(0xFF00D4E6)
private val OwisCyanOnLight = Color(0xFF00A8BA)

private val LogoFont = FontFamily(Font(R.font.owis_logo))     // Montserrat ExtraBold, only O W I S (SIL OFL)

/** The OWIS wordmark of the banner: "OW" in the text colour, "IS" in cyan, with the short cyan bar under it. */
@Composable
fun OwisLogo(modifier: Modifier = Modifier, size: TextUnit = 30.sp, bar: Boolean = true,
             ow: Color = MaterialTheme.colorScheme.onBackground, cyan: Color = if (isSystemInDarkTheme()) OwisCyan else OwisCyanOnLight) {
    Column(modifier) {
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = ow)) { append("OW") }
            withStyle(SpanStyle(color = cyan)) { append("IS") }
        }, fontFamily = LogoFont, fontSize = size, lineHeight = size, letterSpacing = (-0.02).em(size))
        if (bar) Box(Modifier.padding(top = (size.value * 0.18f).dp, start = (size.value * 0.06f).dp)
            .width((size.value * 0.95f).dp).height((size.value * 0.11f).coerceAtLeast(2f).dp).background(cyan))
    }
}

private fun Double.em(size: TextUnit) = (this * size.value).sp

/** Shown for a moment when the app opens: the wordmark of the banner on its dark background. */
@Composable
fun LaunchLogo(onDone: () -> Unit) {
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        fade.animateTo(1f, tween(350)); kotlinx.coroutines.delay(550); fade.animateTo(0f, tween(250)); onDone()
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF111418)), contentAlignment = Alignment.Center) {
        Column(Modifier.alpha(fade.value), horizontalAlignment = Alignment.CenterHorizontally) {
            OwisLogo(size = 64.sp, ow = Color.White, cyan = OwisCyan)
            Spacer(Modifier.height(18.dp))
            Text("Your car. Your tools. Right to repair.", color = Color(0xFFB8C0CC), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

