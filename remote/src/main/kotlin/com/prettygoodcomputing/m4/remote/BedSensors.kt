package com.prettygoodcomputing.m4.remote

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.prettygoodcomputing.m4.core.remote.RemoteControl

/** Feeds the phone's gravity along the screen normal to RemoteControl while the Remote is in front. */
class BedSensors(context: Context, private val onGravityChanged: (Float) -> Unit) : SensorEventListener, RemoteControl.Sensors {

    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    override fun start() {
        gravitySensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun stop() {
        sensorManager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        onGravityChanged(event.values[2])
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
    }
}
