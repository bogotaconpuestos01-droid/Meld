package com.meld.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.android.LocalPlaylistAdder
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_ai_mix_create
import com.metrolist.shared.generated.resources.meld_ai_mix_failed
import com.metrolist.shared.generated.resources.meld_ai_mix_save
import com.metrolist.shared.generated.resources.meld_voice_assistant_choosing
import com.metrolist.shared.generated.resources.n_song
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Under the search bar: has the AI make a mix of what is written there, and then lets it be kept as a playlist. */
@Composable
internal fun AiMixRow(
    query: String,
    onCreate: () -> Unit,
    onSave: () -> Unit = {},
) {
    val request = query.trim()
    val assistant = LocalPlayerConnection.current?.voiceAssistant ?: return
    val addToPlaylist = LocalPlaylistAdder.current
    val last by assistant.mix.collectAsState()
    if (request.isEmpty() || !Settings.shared.voiceAssistantEnabled) return
    val mix = last?.takeIf { it.request == request }
    Surface(
        onClick = {
            onCreate()
            assistant.createMix(request)
        },
        enabled = mix == null || mix is AiMix.Failed,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.heightIn(min = 52.dp).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (mix is AiMix.Choosing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(MetrolistIcons.Outlined.AutoAwesome, contentDescription = null)
            }
            Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(
                    text =
                        when (mix) {
                            null -> stringResource(Res.string.meld_ai_mix_create)
                            is AiMix.Choosing -> stringResource(Res.string.meld_voice_assistant_choosing)
                            is AiMix.Failed -> stringResource(Res.string.meld_ai_mix_failed)
                            is AiMix.Ready -> mix.title ?: request
                        },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (mix is AiMix.Ready) {
                    Text(
                        text = pluralStringResource(Res.plurals.n_song, mix.songs.size, mix.songs.size),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (mix is AiMix.Ready) {
                TextButton(
                    onClick = {
                        onSave()
                        addToPlaylist(mix.songs)
                    },
                ) {
                    Text(stringResource(Res.string.meld_ai_mix_save), color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
    }
}
