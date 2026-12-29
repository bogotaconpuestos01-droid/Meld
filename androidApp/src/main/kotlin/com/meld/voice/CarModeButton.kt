package com.meld.voice

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_car_mode
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

/** Turns car mode on and off; it takes the accent color while it listens. */
@Composable
internal fun CarModeButton() {
    val context = LocalContext.current
    val running by CarModeService.running.collectAsState()
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) CarModeService.start(context)
        }
    val colors = MaterialTheme.colorScheme
    SmallFloatingActionButton(
        onClick = {
            when {
                running -> CarModeService.stop(context)
                CarModeService.hasPermission(context) -> CarModeService.start(context)
                else -> permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        shape = RoundedCornerShape(8.dp),
        containerColor = if (running) colors.primary else colors.primaryContainer,
        contentColor = if (running) colors.onPrimary else colors.onPrimaryContainer,
    ) {
        Icon(MetrolistIcons.Outlined.DirectionsCar, contentDescription = stringResource(Res.string.meld_car_mode))
    }
}
