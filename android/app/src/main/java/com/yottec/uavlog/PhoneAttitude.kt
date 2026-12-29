package com.yottec.uavlog
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.*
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

/** [roll, pitch, heading] in degrees for a phone held upright; null when off or no sensor. Heading is magnetic. */
@Composable fun rememberPhoneAttitude(on: Boolean): State<FloatArray?> {
  val context = LocalContext.current
  val out = remember { mutableStateOf<FloatArray?>(null) }
  DisposableEffect(on) {
    val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    val listener = object : SensorEventListener {
      override fun onSensorChanged(e: SensorEvent) {
        val raw = FloatArray(9); val upright = FloatArray(9); val o = FloatArray(3)
        SensorManager.getRotationMatrixFromVector(raw, e.values)
        SensorManager.remapCoordinateSystem(raw, SensorManager.AXIS_X, SensorManager.AXIS_Z, upright)
        SensorManager.getOrientation(upright, o)
        fun deg(r: Float) = Math.toDegrees(r.toDouble()).toFloat()
        out.value = floatArrayOf(-deg(o[2]), -deg(o[1]), (deg(o[0]) + 360f) % 360f)
      }
      override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
    }
    val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    if (on && sensor != null) manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
    onDispose { manager.unregisterListener(listener); out.value = null }
  }
  return out
}
