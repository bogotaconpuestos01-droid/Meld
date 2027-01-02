package com.meld.voice

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.meld.spotify.ui.ShortcutTile
import com.metrolist.android.R
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.ui.component.AdaptiveModalBottomSheet
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_dj
import com.metrolist.shared.generated.resources.meld_dj_ask
import com.metrolist.shared.generated.resources.meld_dj_breakup
import com.metrolist.shared.generated.resources.meld_dj_hits
import com.metrolist.shared.generated.resources.meld_dj_party
import com.metrolist.shared.generated.resources.meld_dj_popular
import com.metrolist.shared.generated.resources.meld_dj_road
import com.metrolist.shared.settings.Settings
import org.jetbrains.compose.resources.stringResource

/** The home tile of the DJ, or null while the AI that it asks is switched off. */
internal fun djOrionTile(): (@Composable (Modifier) -> Unit)? =
    if (Settings.shared.voiceAssistantEnabled) {
        { modifier -> DjOrionTile(modifier) }
    } else {
        null
    }

@Composable
private fun DjOrionTile(modifier: Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    ShortcutTile(stringResource(Res.string.meld_dj), onClick = { open = true }, modifier) {
        Image(painterResource(R.drawable.dj_orion), contentDescription = null, modifier = Modifier.size(56.dp))
    }
    if (open) DjOrionSheet { open = false }
}

/** Takes a written request, or one of a few ready ones, and has the AI make a mix of it. */
@Composable
private fun DjOrionSheet(onClose: () -> Unit) {
    val assistant = LocalPlayerConnection.current?.voiceAssistant
    val keyboard = LocalSoftwareKeyboardController.current
    var request by rememberSaveable { mutableStateOf("") }
    AdaptiveModalBottomSheet(onDismissRequest = onClose) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Image(
                    painterResource(R.drawable.dj_orion),
                    contentDescription = null,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)),
                )
                Text(stringResource(Res.string.meld_dj), style = MaterialTheme.typography.headlineSmall)
            }
            OutlinedTextField(
                value = request,
                onValueChange = { request = it },
                placeholder = { Text(stringResource(Res.string.meld_dj_ask)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions =
                    KeyboardActions(
                        onGo = {
                            keyboard?.hide()
                            if (request.isNotBlank()) assistant?.createMix(request.trim())
                        },
                    ),
                maxLines = 3,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    Res.string.meld_dj_party,
                    Res.string.meld_dj_popular,
                    Res.string.meld_dj_breakup,
                    Res.string.meld_dj_road,
                    Res.string.meld_dj_hits,
                ).forEach { resource ->
                    val ready = stringResource(resource)
                    SuggestionChip(
                        onClick = {
                            keyboard?.hide()
                            request = ready
                            assistant?.createMix(ready)
                        },
                        label = { Text(ready) },
                    )
                }
            }
            AiMixRow(request, onCreate = { keyboard?.hide() }, onSave = onClose)
        }
    }
}
