package com.simple.macro

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TaskReceiver : BroadcastReceiver() {

    companion object {
        private const val PREFS_NAME = "macro_tasks_prefs"
        private const val KEY_LOGS_PREFIX = "section_logs_"
        private const val MAX_LOGS_PER_SECTION = 6
        private const val ONE_DAY_MS = 24L * 60L * 60L * 1000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val target = intent.getStringExtra("TARGET_SETTING") ?: return
        val action = intent.getStringExtra("ACTION_TYPE") ?: return
        val taskId = intent.getIntExtra("TASK_ID", 0)
        val repeatDaily = intent.getBooleanExtra("REPEAT_DAILY", false)

        val resultLog = when (target) {
            "bluetooth" -> handleBluetooth(context, action)
            "sound" -> handleSound(context, intent, action)
            "dnd" -> handleDnd(context, action)
            else -> "Skipped restricted target: $target"
        }

        appendSectionLog(context, target, resultLog)

        // If marked as Repeat Daily, reschedule the next alarm for +24h
        if (repeatDaily) {
            rescheduleNextDay(context, intent, taskId)
        }
    }

    private fun handleBluetooth(context: Context, action: String): String {
        return try {
            val adapter: BluetoothAdapter? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                manager?.adapter
            } else {
                @Suppress("DEPRECATION")
                BluetoothAdapter.getDefaultAdapter()
            }

            if (adapter == null) {
                "Bluetooth failed: not supported on device"
            } else if (action == "enable") {
                @Suppress("DEPRECATION")
                adapter.enable()
                "Executed: Bluetooth Enabled"
            } else {
                @Suppress("DEPRECATION")
                adapter.disable()
                "Executed: Bluetooth Disabled"
            }
        } catch (e: SecurityException) {
            "Bluetooth failed: missing permission"
        } catch (e: Exception) {
            "Bluetooth error: ${e.message ?: "unknown"}"
        }
    }

    private fun handleSound(context: Context, intent: Intent, action: String): String {
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

            if (action == "set_volume") {
                val streamKey = intent.getStringExtra("VOLUME_STREAM") ?: "media"
                val percent = intent.getIntExtra("VOLUME_PERCENT", 50).coerceIn(0, 100)
                val (streamName, streamType) = when (streamKey) {
                    "ring" -> "Ring" to AudioManager.STREAM_RING
                    "alarm" -> "Alarm" to AudioManager.STREAM_ALARM
                    else -> "Media" to AudioManager.STREAM_MUSIC
                }

                val maxVol = audioManager.getStreamMaxVolume(streamType)
                val targetVol = (maxVol * percent) / 100
                audioManager.setStreamVolume(streamType, targetVol, 0)
                "Executed: $streamName Volume → $percent%"
            } else {
                val mute = action == "disable"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val direction = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
                    audioManager.adjustStreamVolume(AudioManager.STREAM_RING, direction, 0)
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.setStreamMute(AudioManager.STREAM_RING, mute)
                }
                if (mute) "Executed: Ring Muted" else "Executed: Ring Unmuted"
            }
        } catch (e: SecurityException) {
            "Sound failed: DND/Policy permission required"
        } catch (e: Exception) {
            "Sound error: ${e.message ?: "unknown"}"
        }
    }

    private fun handleDnd(context: Context, action: String): String {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (!nm.isNotificationPolicyAccessGranted) {
                    return "DND skipped: grant Notification Policy access in Settings"
                }
                val filter = if (action == "enable") {
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY
                } else {
                    NotificationManager.INTERRUPTION_FILTER_ALL
                }
                nm.setInterruptionFilter(filter)
                if (action == "enable") "Executed: DND Enabled" else "Executed: DND Disabled"
            } else {
                "DND unsupported on this Android version"
            }
        } catch (e: Exception) {
            "DND error: ${e.message ?: "unknown"}"
        }
    }

    private fun rescheduleNextDay(context: Context, originalIntent: Intent, taskId: Int) {
        val nextIntent = Intent(context, TaskReceiver::class.java).apply {
            putExtras(originalIntent)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val pendingIntent = PendingIntent.getBroadcast(context, taskId, nextIntent, flags)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nextTrigger = System.currentTimeMillis() + ONE_DAY_MS

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTrigger, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, nextTrigger, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, nextTrigger, pendingIntent)
        }
    }

    private fun appendSectionLog(context: Context, targetKey: String, message: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_LOGS_PREFIX + targetKey
        val existing = JSONArray(prefs.getString(key, "[]") ?: "[]")

        val updated = JSONArray()
        val timeFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        updated.put("[${timeFormat.format(Date())}] $message")

        for (i in 0 until minOf(existing.length(), MAX_LOGS_PER_SECTION - 1)) {
            updated.put(existing.getString(i))
        }
        prefs.edit().putString(key, updated.toString()).apply()
    }
}