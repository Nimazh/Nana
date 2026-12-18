package app.luma.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.luma.R
import app.luma.data.*
import app.luma.playback.PlayerUiState
import app.luma.ui.components.*
import app.luma.ui.theme.Nana
import app.luma.ui.theme.themedBackground

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke

@Composable
fun OnboardingScreen(onAllow: () -> Unit, onImport: () -> Unit, onDemo: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().themedBackground()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
        ) {
            Spacer(Modifier.height(48.dp))
            val accent = Nana.Accent
            Canvas(Modifier.size(132.dp).align(Alignment.CenterHorizontally)) {
                val c = Offset(size.width / 2, size.height / 2)
                drawCircle(Color.White.copy(alpha = 0.06f), size.minDimension / 2, c)
                drawCircle(Color.White.copy(alpha = 0.12f), size.minDimension / 2 * 0.72f, c, style = Stroke(1.dp.toPx()))
                drawCircle(Color.White.copy(alpha = 0.18f), size.minDimension / 2 * 0.46f, c, style = Stroke(1.dp.toPx()))
                drawCircle(accent, size.minDimension * 0.07f, c)
            }
            Spacer(Modifier.height(40.dp))
            Text(stringResource(R.string.onb_title), style = MaterialTheme.typography.headlineMedium, color = Nana.Text, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.onb_body), style = MaterialTheme.typography.bodyLarge, color = Nana.Muted)
            Spacer(Modifier.height(24.dp))
            Step("1", stringResource(R.string.onb_step1))
            Step("2", stringResource(R.string.onb_step2))
            Spacer(Modifier.height(32.dp))
            PillButton(stringResource(R.string.onb_allow), onAllow, Modifier.fillMaxWidth(), icon = Icons.Rounded.LibraryMusic)
            Spacer(Modifier.height(10.dp))
            PillButton(stringResource(R.string.onb_import), onImport, Modifier.fillMaxWidth(), icon = Icons.Rounded.FolderOpen, primary = false)
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onDemo, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = Nana.Text)) {
                Text(stringResource(R.string.onb_demo), style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Step(n: String, text: String) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(26.dp).background(Nana.Raised, CircleShape), contentAlignment = Alignment.Center) {
            Text(n, style = MaterialTheme.typography.labelMedium, color = Nana.Accent)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Nana.Text, modifier = Modifier.padding(start = 12.dp, top = 3.dp))
    }
}
