package app.openradio.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.openradio.BuildConfig
import app.openradio.R
import app.openradio.ui.components.NipperLogo
import app.openradio.ui.openSupportPage

@Composable
internal fun AboutScreen(onBack: () -> Unit, onOpenSleepCredits: () -> Unit = {}) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("About", style = MaterialTheme.typography.headlineMedium)
        }
        NipperLogo(
            contentDescription = "Nipper FM logo",
            modifier = Modifier.size(180.dp),
        )
        Text(
            "Nipper FM lets you listen to live radio from around the world. Discover new stations, save your favorites, and quickly return to stations you’ve listened to recently.",
            modifier = Modifier.widthIn(max = 480.dp).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        SupporterBadge.AboutSection()
        if (BuildConfig.SUPPORT_PROMPT_ENABLED) {
            OutlinedButton(onClick = { openSupportPage(context) }) {
                Text(stringResource(R.string.support_project))
            }
        }
        TextButton(onClick = onOpenSleepCredits) {
            Text("Sleep sound credits")
        }
    }
}
