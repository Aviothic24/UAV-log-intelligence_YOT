package com.yottec.uavlog
import android.app.Activity
import android.content.*
import android.content.pm.ActivityInfo
import android.os.BatteryManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

/** Holds the screen in portrait while the HUD is shown, so the frame never turns with the phone. */
@Composable fun LockPortrait() {
  val activity = LocalContext.current as? Activity
  DisposableEffect(activity) {
    val before = activity?.requestedOrientation
    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    onDispose { if (before != null) activity.requestedOrientation = before }
  }
}

/** The phone's own battery level in percent, or null if Android does not report it. */
@Composable fun rememberPhoneBattery(): Int? {
  val context = LocalContext.current
  var percent by remember { mutableStateOf<Int?>(null) }
  DisposableEffect(context) {
    fun read(i: Intent?) {
      val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
      val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
      if (level >= 0 && scale > 0) percent = level * 100 / scale
    }
    val receiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = read(i) }
    read(context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
    onDispose { context.unregisterReceiver(receiver) }
  }
  return percent
}
