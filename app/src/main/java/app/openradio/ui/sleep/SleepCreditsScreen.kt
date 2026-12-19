package app.openradio.ui.sleep

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.openradio.domain.SleepSoundCatalog
import app.openradio.ui.components.NipperSubTopBar

@Composable
internal fun SleepCreditsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val sounds = remember(context) {
        SleepSoundCatalog.load(context.applicationContext).getOrDefault(emptyList())
    }

    Column(Modifier.fillMaxSize()) {
        NipperSubTopBar(title = "Sleep sound credits", onBack = onBack)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "All bundled sleep sounds are stored offline and released under CC0 1.0 " +
                        "(Public Domain Dedication). White, pink, and brown noise loops were " +
                        "generated locally with ffmpeg anoisesrc.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
            }
            items(sounds, key = { it.id }) { sound ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(sound.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Creator: ${sound.creator}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Licence: ${sound.license}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (sound.sourceUrl.isNotBlank()) {
                        Text(
                            "Source: ${sound.sourceUrl}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (sound.source.isNotBlank()) {
                        Text(
                            "Source: ${sound.source}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (sound.modifications.isNotBlank()) {
                        Text(
                            "Modifications: ${sound.modifications}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }
}
