package com.zhousl.aether.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zhousl.aether.IslandCapability
import com.zhousl.aether.R
import com.zhousl.aether.RunPreview
import com.zhousl.aether.aetherRuntime
import com.zhousl.aether.islandCapability
import com.zhousl.aether.ui.theme.AetherOnSurfaceVariant

@Composable
internal fun RunControlSettings(background: Boolean) {
    val context = LocalContext.current
    val runtime = context.aetherRuntime
    val controls = runtime.runControls
    val options by controls.options.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var capability by remember { mutableStateOf(islandCapability(context)) }
    var exempt by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                capability = islandCapability(context)
                exempt = context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (!background) {
        Text(stringResource(R.string.run_background_off), style = MaterialTheme.typography.bodySmall,
            color = AetherOnSurfaceVariant)
        return
    }
    val description = when (capability) {
        IslandCapability.AVAILABLE -> R.string.run_island_on
        IslandCapability.OS_TOO_OLD -> R.string.run_island_old
        IslandCapability.NOTIFICATIONS_OFF -> R.string.run_denied
        IslandCapability.CHANNEL_OFF -> R.string.run_no_channel
        IslandCapability.NOT_PROMOTED -> R.string.run_island_disabled
    }
    SettingsToggleRow(stringResource(R.string.run_island), stringResource(description), options.island) {
        controls.update(controls.options.value.copy(island = it))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(modifier = Modifier.weight(1f).heightIn(min = 48.dp), onClick = {
            val result = runtime.notificationController.preview(options.island)
            val feedback = when (result) {
                RunPreview.LIVE -> R.string.run_preview_sent
                RunPreview.STANDARD -> R.string.run_preview_fallback
                RunPreview.BLOCKED -> R.string.run_preview_error
            }
            Toast.makeText(context, feedback, Toast.LENGTH_SHORT).show()
        }) { Text(stringResource(R.string.run_preview)) }
        TextButton(modifier = Modifier.weight(1f).heightIn(min = 48.dp), onClick = {
            context.launchRunSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text(stringResource(R.string.run_notifications)) }
    }
    SettingsToggleRow(stringResource(R.string.run_battery), stringResource(R.string.run_battery_desc), options.awake) {
        controls.update(controls.options.value.copy(awake = it))
    }
    TextButton(onClick = { context.launchRunSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
        modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(if (exempt) R.string.run_battery_exempt else R.string.run_battery_limited))
    }
}

private fun Context.launchRunSettings(intent: Intent) {
    runCatching { startActivity(intent) }.recoverCatching {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }.onFailure { Toast.makeText(this, R.string.run_no_settings, Toast.LENGTH_SHORT).show() }
}
