package com.simple.macro

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.net.wifi.WifiManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent


import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    enum class TargetSetting(val key: String, val displayName: String, val isOneShot: Boolean = false) {
        WIFI("wifi", "Wi-Fi"),
        BLUETOOTH("bluetooth", "Bluetooth"),
        SOUND("sound", "Sound"),
        DND("dnd", "DND"),
        LOCATION("location", "Live Location", isOneShot = true),
        POWER_SAVER("power_saver", "Power Saver", isOneShot = true),
        SCREENSHOT("screenshot", "Screenshot", isOneShot = true),
        SCREEN_RECORD("screen_record", "Screen Record", isOneShot = true);

        companion object {
            fun fromKey(key: String): TargetSetting =
                entries.firstOrNull { it.key == key } ?: WIFI
        }
    }

    enum class ActionType(val key: String, val displayName: String) {
        ENABLE("enable", "Enable"),
        DISABLE("disable", "Disable"),
        SET_VOLUME("set_volume", "Set Volume"),
        TRIGGER("trigger", "Run");

        companion object {
            fun fromKey(key: String): ActionType =
                entries.firstOrNull { it.key == key } ?: DISABLE
        }
    }

    enum class VolumeStream(val key: String, val displayName: String, val androidStream: Int) {
        MEDIA("media", "Media", AudioManager.STREAM_MUSIC),
        RING("ring", "Ring", AudioManager.STREAM_RING),
        ALARM("alarm", "Alarm", AudioManager.STREAM_ALARM);

        companion object {
            fun fromKey(key: String): VolumeStream =
                entries.firstOrNull { it.key == key } ?: MEDIA
        }
    }

    data class ScheduledTask(
        val id: Int,
        val target: TargetSetting,
        val action: ActionType,
        val triggerAtMillis: Long,
        val repeatDaily: Boolean,
        val volumeStreamKey: String = "",
        val volumePercent: Int = -1,
        val logText: String
    )

    companion object {
        private const val PREFS_NAME = "macro_tasks_prefs"
        private const val KEY_TASKS = "saved_tasks_json"
        private const val KEY_LOGS_PREFIX = "section_logs_"
        private const val MAX_LOGS_PER_SECTION = 6
        private const val ONE_DAY_MS = 24L * 60L * 60L * 1000L
    }

    private var selectedTarget: TargetSetting = TargetSetting.WIFI
    private var selectedAction: ActionType = ActionType.DISABLE
    private var selectedVolumeStream: VolumeStream = VolumeStream.MEDIA
    private var selectedVolumePercent: Int = 50
    private var selectedDateTimeMillis: Long? = null

    private lateinit var tvSelectedTargetBadge: TextView
    private lateinit var targetButtons: List<Pair<TargetSetting, MaterialButton>>
    private lateinit var layoutActionSection: LinearLayout
    private lateinit var btnActionEnable: MaterialButton
    private lateinit var btnActionDisable: MaterialButton

    private lateinit var layoutVolumeControl: LinearLayout
    private lateinit var btnStreamMedia: MaterialButton
    private lateinit var btnStreamRing: MaterialButton
    private lateinit var btnStreamAlarm: MaterialButton
    private lateinit var seekVolume: SeekBar
    private lateinit var tvVolumePercent: TextView

    private lateinit var etHours: EditText
    private lateinit var etMinutes: EditText
    private lateinit var etSeconds: EditText
    private lateinit var btnPickDateTime: MaterialButton
    private lateinit var tvPickedDateTime: TextView
    private lateinit var cbRepeatDaily: CheckBox

    private lateinit var btnScheduleTask: MaterialButton
    private lateinit var btnClearAll: MaterialButton
    private lateinit var tvEmptyState: TextView
    private lateinit var rvTasks: RecyclerView

    private lateinit var tvSectionLogsHeader: TextView
    private lateinit var tvSectionLogsBody: TextView

    private val tasks = mutableListOf<ScheduledTask>()
    private lateinit var taskAdapter: TaskAdapter
    private val tickerHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val expired = tasks.filter { it.triggerAtMillis <= now }
            if (expired.isNotEmpty()) {
                for (t in expired) {
                    if (t.repeatDaily) {
                        val nextTask = t.copy(triggerAtMillis = t.triggerAtMillis + ONE_DAY_MS)
                        tasks[tasks.indexOf(t)] = nextTask
                        scheduleSystemAlarm(nextTask)
                        appendSectionLog(t.target, "Repeated (+24h): ${t.logText}")
                    } else {
                        tasks.remove(t)
                        appendSectionLog(t.target, "Triggered: ${t.logText}")
                    }
                }
                saveTasks()
                renderSectionLogs(selectedTarget)
            }
            refreshActiveTaskList()
            tickerHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupTargetListeners()
        setupActionListeners()
        setupVolumeControls()
        setupPresetButtons()
        setupRecyclerView()

        loadTasks()
        selectTarget(TargetSetting.WIFI)
    }

    override fun onResume() {
        super.onResume()
        tickerHandler.post(tickerRunnable)
    }

    override fun onPause() {
        super.onPause()
        tickerHandler.removeCallbacks(tickerRunnable)
    }

    private fun initViews() {
        tvSelectedTargetBadge = findViewById(R.id.tvSelectedTargetBadge)

        targetButtons = listOf(
            TargetSetting.WIFI to findViewById(R.id.btnTargetWifi),
            TargetSetting.BLUETOOTH to findViewById(R.id.btnTargetBluetooth),
            TargetSetting.SOUND to findViewById(R.id.btnTargetSound),
            TargetSetting.DND to findViewById(R.id.btnTargetDnd),
            TargetSetting.LOCATION to findViewById(R.id.btnTargetLocation),
            TargetSetting.POWER_SAVER to findViewById(R.id.btnTargetPowerSaver),
            TargetSetting.SCREENSHOT to findViewById(R.id.btnTargetScreenshot),
            TargetSetting.SCREEN_RECORD to findViewById(R.id.btnTargetScreenRecord)
        )

        layoutActionSection = findViewById(R.id.layoutActionSection)
        btnActionEnable = findViewById(R.id.btnActionEnable)
        btnActionDisable = findViewById(R.id.btnActionDisable)

        layoutVolumeControl = findViewById(R.id.layoutVolumeControl)
        btnStreamMedia = findViewById(R.id.btnStreamMedia)
        btnStreamRing = findViewById(R.id.btnStreamRing)
        btnStreamAlarm = findViewById(R.id.btnStreamAlarm)
        seekVolume = findViewById(R.id.seekVolume)
        tvVolumePercent = findViewById(R.id.tvVolumePercent)

        etHours = findViewById(R.id.etHours)
        etMinutes = findViewById(R.id.etMinutes)
        etSeconds = findViewById(R.id.etSeconds)
        btnPickDateTime = findViewById(R.id.btnPickDateTime)
        tvPickedDateTime = findViewById(R.id.tvPickedDateTime)
        cbRepeatDaily = findViewById(R.id.cbRepeatDaily)

        btnScheduleTask = findViewById(R.id.btnScheduleTask)
        btnClearAll = findViewById(R.id.btnClearAll)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        rvTasks = findViewById(R.id.rvTasks)

        tvSectionLogsHeader = findViewById(R.id.tvSectionLogsHeader)
        tvSectionLogsBody = findViewById(R.id.tvSectionLogsBody)

        btnPickDateTime.setOnClickListener { openDateTimePicker() }
        btnScheduleTask.setOnClickListener { scheduleMacro() }
        btnClearAll.setOnClickListener { clearAllTasks() }
    }

    private fun setupTargetListeners() {
        for ((target, button) in targetButtons) {
            button.setOnClickListener { selectTarget(target) }
        }
    }

    private fun setupActionListeners() {
        btnActionEnable.setOnClickListener {
            selectedAction = ActionType.ENABLE
            updateActionButtonsUi()
        }
        btnActionDisable.setOnClickListener {
            selectedAction = ActionType.DISABLE
            updateActionButtonsUi()
        }
    }

    private fun setupVolumeControls() {
        val streamButtons = listOf(
            VolumeStream.MEDIA to btnStreamMedia,
            VolumeStream.RING to btnStreamRing,
            VolumeStream.ALARM to btnStreamAlarm
        )
        for ((stream, btn) in streamButtons) {
            btn.setOnClickListener {
                selectedVolumeStream = stream
                updateVolumeStreamButtons()
            }
        }
        seekVolume.progress = selectedVolumePercent
        tvVolumePercent.text = "$selectedVolumePercent%"
        seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedVolumePercent = progress
                tvVolumePercent.text = "$progress%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        updateVolumeStreamButtons()
    }

    private fun updateVolumeStreamButtons() {
        val streamButtons = listOf(
            VolumeStream.MEDIA to btnStreamMedia,
            VolumeStream.RING to btnStreamRing,
            VolumeStream.ALARM to btnStreamAlarm
        )
        for ((stream, btn) in streamButtons) {
            val active = stream == selectedVolumeStream
            btn.strokeWidth = dpToPx(if (active) 2 else 1)
            btn.strokeColor = ColorStateList.valueOf(Color.parseColor(if (active) "#3B82F6" else "#334155"))
            btn.setBackgroundColor(Color.parseColor(if (active) "#1D283A" else "#0F172A"))
            btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#94A3B8"))
        }
    }

    private fun setupPresetButtons() {
        findViewById<MaterialButton>(R.id.btnPreset1m).setOnClickListener { setDelayInputs(0, 1, 0) }
        findViewById<MaterialButton>(R.id.btnPreset5m).setOnClickListener { setDelayInputs(0, 5, 0) }
        findViewById<MaterialButton>(R.id.btnPreset15m).setOnClickListener { setDelayInputs(0, 15, 0) }
        findViewById<MaterialButton>(R.id.btnPreset30m).setOnClickListener { setDelayInputs(0, 30, 0) }
        findViewById<MaterialButton>(R.id.btnPreset1h).setOnClickListener { setDelayInputs(1, 0, 0) }
    }

    private fun setDelayInputs(hours: Int, minutes: Int, seconds: Int) {
        selectedDateTimeMillis = null
        tvPickedDateTime.visibility = View.GONE
        etHours.setText(if (hours > 0) hours.toString() else "")
        etMinutes.setText(if (minutes > 0) minutes.toString() else "")
        etSeconds.setText(if (seconds > 0) seconds.toString() else "")
    }

    private fun openDateTimePicker() {
        val cal = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, year, month, day ->
                cal.set(Calendar.YEAR, year)
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, day)
                TimePickerDialog(
                    this,
                    { _, hour, minute ->
                        cal.set(Calendar.HOUR_OF_DAY, hour)
                        cal.set(Calendar.MINUTE, minute)
                        cal.set(Calendar.SECOND, 0)
                        selectedDateTimeMillis = cal.timeInMillis
                        tvPickedDateTime.visibility = View.VISIBLE
                        tvPickedDateTime.text = "Scheduled date: ${timeFormat.format(cal.time)}"
                    },
                    cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE),
                    false
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun setupRecyclerView() {
        taskAdapter = TaskAdapter { task -> cancelTask(task) }
        rvTasks.layoutManager = LinearLayoutManager(this)
        rvTasks.adapter = taskAdapter
    }

    private fun selectTarget(target: TargetSetting) {
        selectedTarget = target
        tvSelectedTargetBadge.text = "Selected: ${target.displayName}"

        for ((setting, button) in targetButtons) {
            val isCurrent = setting == selectedTarget
            button.strokeWidth = dpToPx(if (isCurrent) 2 else 1)
            button.strokeColor = ColorStateList.valueOf(
                Color.parseColor(if (isCurrent) "#3B82F6" else "#334155")
            )
            button.setBackgroundColor(Color.parseColor(if (isCurrent) "#1D283A" else "#0F172A"))
            button.setTextColor(Color.parseColor(if (isCurrent) "#FFFFFF" else "#94A3B8"))
        }

        val isSound = target == TargetSetting.SOUND
        layoutVolumeControl.visibility = if (isSound) View.VISIBLE else View.GONE
        layoutActionSection.visibility = if (isSound || target.isOneShot) View.GONE else View.VISIBLE

        selectedAction = when {
            isSound -> ActionType.SET_VOLUME
            target.isOneShot -> ActionType.TRIGGER
            selectedAction == ActionType.SET_VOLUME || selectedAction == ActionType.TRIGGER -> ActionType.DISABLE
            else -> selectedAction
        }

        updateActionButtonsUi()
        renderSectionLogs(target)
        refreshActiveTaskList()
    }

    private fun updateActionButtonsUi() {
        if (selectedTarget == TargetSetting.SOUND || selectedTarget.isOneShot) return
        if (selectedAction == ActionType.ENABLE) {
            btnActionEnable.strokeWidth = dpToPx(2)
            btnActionEnable.strokeColor = ColorStateList.valueOf(Color.parseColor("#10B981"))
            btnActionEnable.setBackgroundColor(Color.parseColor("#064E3B"))
            btnActionEnable.setTextColor(Color.WHITE)

            btnActionDisable.strokeWidth = dpToPx(1)
            btnActionDisable.strokeColor = ColorStateList.valueOf(Color.parseColor("#334155"))
            btnActionDisable.setBackgroundColor(Color.parseColor("#1E293B"))
            btnActionDisable.setTextColor(Color.parseColor("#94A3B8"))
        } else {
            btnActionDisable.strokeWidth = dpToPx(2)
            btnActionDisable.strokeColor = ColorStateList.valueOf(Color.parseColor("#EF4444"))
            btnActionDisable.setBackgroundColor(Color.parseColor("#7F1D1D"))
            btnActionDisable.setTextColor(Color.WHITE)

            btnActionEnable.strokeWidth = dpToPx(1)
            btnActionEnable.strokeColor = ColorStateList.valueOf(Color.parseColor("#334155"))
            btnActionEnable.setBackgroundColor(Color.parseColor("#1E293B"))
            btnActionEnable.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    private fun scheduleMacro() {
        val now = System.currentTimeMillis()
        val picked = selectedDateTimeMillis
        val triggerAt = if (picked != null && picked > now) {
            picked
        } else {
            val hours = etHours.text.toString().toLongOrNull() ?: 0L
            val minutes = etMinutes.text.toString().toLongOrNull() ?: 0L
            val seconds = etSeconds.text.toString().toLongOrNull() ?: 0L
            val delayMillis = ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L
            if (delayMillis <= 0L) {
                Toast.makeText(this, "Pick a future date or enter a delay > 0 sec.", Toast.LENGTH_SHORT).show()
                return
            }
            now + delayMillis
        }

        selectedDateTimeMillis = null
        tvPickedDateTime.visibility = View.GONE

        val taskId = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        val repeatDaily = cbRepeatDaily.isChecked
        val whenText = timeFormat.format(Date(triggerAt))

        val description = when (selectedAction) {
            ActionType.SET_VOLUME -> "${selectedVolumeStream.displayName} Vol → $selectedVolumePercent% ($whenText)"

            ActionType.TRIGGER -> "Run ${selectedTarget.displayName} ($whenText)"
            else -> "${selectedAction.displayName} ${selectedTarget.displayName} ($whenText)"
        } + if (repeatDaily) " • Daily" else ""

        val task = ScheduledTask(
            id = taskId,
            target = selectedTarget,
            action = selectedAction,
            triggerAtMillis = triggerAt,
            repeatDaily = repeatDaily,
            volumeStreamKey = if (selectedAction == ActionType.SET_VOLUME) selectedVolumeStream.key else "",
            volumePercent = if (selectedAction == ActionType.SET_VOLUME) selectedVolumePercent else -1,
            logText = description
        )

        scheduleSystemAlarm(task)
        tasks.add(task)
        saveTasks()
        appendSectionLog(selectedTarget, "Scheduled: $description")
        renderSectionLogs(selectedTarget)
        refreshActiveTaskList()

        Toast.makeText(this, "Scheduled: $description", Toast.LENGTH_SHORT).show()
    }

    private fun scheduleSystemAlarm(task: ScheduledTask) {
        val intent = Intent(this, TaskReceiver::class.java).apply {
            putExtra("TARGET_SETTING", task.target.key)
            putExtra("ACTION_TYPE", task.action.key)
            putExtra("TASK_ID", task.id)
            putExtra("REPEAT_DAILY", task.repeatDaily)
            if (task.volumeStreamKey.isNotEmpty()) {
                putExtra("VOLUME_STREAM", task.volumeStreamKey)
                putExtra("VOLUME_PERCENT", task.volumePercent)
            }
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(this, task.id, intent, flags)
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.triggerAtMillis, pi)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, task.triggerAtMillis, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, task.triggerAtMillis, pi)
        }
    }

    private fun cancelTask(task: ScheduledTask) {
        val intent = Intent(this, TaskReceiver::class.java)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(this, task.id, intent, flags)
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pi)

        tasks.removeAll { it.id == task.id }
        saveTasks()
        appendSectionLog(task.target, "Canceled: ${task.logText}")
        if (task.target == selectedTarget) renderSectionLogs(selectedTarget)
        refreshActiveTaskList()
    }

    private fun clearAllTasks() {
        tasks.toList().forEach { cancelTask(it) }
    }

    private fun refreshActiveTaskList() {
        val currentFirst = tasks.filter { it.target == selectedTarget }.sortedBy { it.triggerAtMillis }
        val othersAfter = tasks.filter { it.target != selectedTarget }.sortedBy { it.triggerAtMillis }
        val sorted = currentFirst + othersAfter
        taskAdapter.submit(sorted)

        val isEmpty = sorted.isEmpty()
        tvEmptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        btnClearAll.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun appendSectionLog(target: TargetSetting, message: String) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_LOGS_PREFIX + target.key
        val existing = JSONArray(prefs.getString(key, "[]") ?: "[]")
        val updated = JSONArray()
        updated.put("[${timeFormat.format(Date())}] $message")
        for (i in 0 until minOf(existing.length(), MAX_LOGS_PER_SECTION - 1)) {
            updated.put(existing.getString(i))
        }
        prefs.edit().putString(key, updated.toString()).apply()
    }

    private fun renderSectionLogs(target: TargetSetting) {
        tvSectionLogsHeader.text = "RECENT LOGS — ${target.displayName.uppercase(Locale.US)} (MAX 6)"
        val raw = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LOGS_PREFIX + target.key, "[]") ?: "[]"
        try {
            val array = JSONArray(raw)
            if (array.length() == 0) {
                tvSectionLogsBody.text = "No past logs for ${target.displayName}."
                return
            }
            val sb = StringBuilder()
            for (i in 0 until array.length()) {
                sb.append("• ").append(array.getString(i))
                if (i < array.length() - 1) sb.append("\n")
            }
            tvSectionLogsBody.text = sb.toString()
        } catch (_: Exception) {
            tvSectionLogsBody.text = "No past logs for ${target.displayName}."
        }
    }

    private fun saveTasks() {
        val array = JSONArray()
        for (task in tasks) {
            array.put(
                JSONObject().apply {
                    put("id", task.id)
                    put("target", task.target.key)
                    put("action", task.action.key)
                    put("triggerAt", task.triggerAtMillis)
                    put("repeatDaily", task.repeatDaily)
                    put("volumeStream", task.volumeStreamKey)
                    put("volumePercent", task.volumePercent)
                    put("log", task.logText)
                }
            )
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TASKS, array.toString())
            .apply()
    }

    private fun loadTasks() {
        tasks.clear()
        val raw = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TASKS, null) ?: return
        val now = System.currentTimeMillis()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val triggerAt = obj.getLong("triggerAt")
                if (triggerAt > now) {
                    tasks.add(
                        ScheduledTask(
                            id = obj.getInt("id"),
                            target = TargetSetting.fromKey(obj.getString("target")),
                            action = ActionType.fromKey(obj.getString("action")),
                            triggerAtMillis = triggerAt,
                            repeatDaily = obj.optBoolean("repeatDaily", false),
                            volumeStreamKey = obj.optString("volumeStream", ""),
                            volumePercent = obj.optInt("volumePercent", -1),
                            logText = obj.optString("log", "Scheduled macro")
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        refreshActiveTaskList()
    }

    private fun formatDuration(millis: Long): String {
        val safe = maxOf(0L, millis)
        val days = TimeUnit.MILLISECONDS.toDays(safe)
        val hours = TimeUnit.MILLISECONDS.toHours(safe) % 24
        val minutes = TimeUnit.MILLISECONDS.toMinutes(safe) % 60
        val seconds = TimeUnit.MILLISECONDS.toSeconds(safe) % 60
        return if (days > 0) {
            String.format(Locale.US, "%dd %02d:%02d:%02d", days, hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        }
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    inner class TaskAdapter(
        private val onCancel: (ScheduledTask) -> Unit
    ) : RecyclerView.Adapter<TaskAdapter.TaskViewHolder>() {

        private var items: List<ScheduledTask> = emptyList()

        fun submit(newItems: List<ScheduledTask>) {
            items = newItems
            notifyDataSetChanged()
        }

        inner class TaskViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvTitle: TextView = view.findViewById(R.id.tvTaskTitle)
            val tvCountdown: TextView = view.findViewById(R.id.tvTaskCountdown)
            val tvLog: TextView = view.findViewById(R.id.tvTaskLog)
            val btnCancel: MaterialButton = view.findViewById(R.id.btnCancelTask)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TaskViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_task, parent, false)
            return TaskViewHolder(view)
        }

        override fun onBindViewHolder(holder: TaskViewHolder, position: Int) {
            val item = items[position]
            val remaining = item.triggerAtMillis - System.currentTimeMillis()
            val prefix = when (item.action) {
                ActionType.SET_VOLUME -> "${VolumeStream.fromKey(item.volumeStreamKey).displayName} Vol ${item.volumePercent}%"
                ActionType.TRIGGER -> "Run ${item.target.displayName}"
                else -> "${item.action.displayName} ${item.target.displayName}"
            }
            val sectionTag = if (item.target == selectedTarget) "★ " else ""
            holder.tvTitle.text = "$sectionTag$prefix${if (item.repeatDaily) " (Daily)" else ""}"
            holder.tvCountdown.text = formatDuration(remaining)
            holder.tvLog.text = item.logText
            holder.btnCancel.setOnClickListener { onCancel(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}


class MacroAccessibilityService : AccessibilityService() {
    companion object {
        var instance: MacroAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    fun takeGlobalScreenshot(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            val prefs = context.getSharedPreferences("macro_tasks_prefs", Context.MODE_PRIVATE)
            val raw = prefs.getString("saved_tasks_json", null) ?: return
            val now = System.currentTimeMillis()
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val triggerAt = obj.getLong("triggerAt")
                    if (triggerAt <= now) continue

                    val taskId = obj.getInt("id")
                    val taskIntent = Intent(context, TaskReceiver::class.java).apply {
                        putExtra("TARGET_SETTING", obj.getString("target"))
                        putExtra("ACTION_TYPE", obj.getString("action"))
                        putExtra("TASK_ID", taskId)
                        putExtra("REPEAT_DAILY", obj.optBoolean("repeatDaily", false))
                        putExtra("VOLUME_STREAM", obj.optString("volumeStream", ""))
                        putExtra("VOLUME_PERCENT", obj.optInt("volumePercent", -1))
                    }

                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }

                    val pi = PendingIntent.getBroadcast(context, taskId, taskIntent, flags)
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                        } else {
                            alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                        }
                    } catch (_: SecurityException) {
                        alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }
}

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
            "wifi" -> handleWifi(context, action)
            "bluetooth" -> handleBluetooth(context, action)
            "sound" -> handleSound(context, intent, action)
            "dnd" -> handleDnd(context, action)
            "screenshot" -> handleScreenshot()
            "location" -> openSystemSettings(context, Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Opened Location Settings")
            "power_saver" -> openSystemSettings(context, Settings.ACTION_BATTERY_SAVER_SETTINGS, "Opened Battery Saver Settings")
            "screen_record" -> openSystemSettings(context, Settings.ACTION_CAST_SETTINGS, "Opened Screen Cast / Record prompt")
            else -> "Skipped target: $target"
        }

        appendSectionLog(context, target, resultLog)

        if (repeatDaily) {
            rescheduleNextDay(context, intent, taskId)
        }
    }

    private fun handleWifi(context: Context, action: String): String {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val enable = action == "enable"
            @Suppress("DEPRECATION")
            val ok = wifiManager.setWifiEnabled(enable)
            if (ok) {
                if (enable) "Executed: Wi-Fi Enabled" else "Executed: Wi-Fi Disabled"
            } else {
                openSystemSettings(context, Settings.ACTION_WIFI_SETTINGS, "Opened Wi-Fi Settings")
            }
        } catch (e: Exception) {
            "Wi-Fi error: ${e.message ?: "unknown"}"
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
            if (adapter == null) return "Bluetooth failed: unsupported"
            @Suppress("DEPRECATION")
            if (action == "enable") {
                adapter.enable()
                "Executed: Bluetooth Enabled"
            } else {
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
                audioManager.setStreamVolume(streamType, (maxVol * percent) / 100, 0)
                "Executed: $streamName Volume → $percent%"
            } else {
                val mute = action == "disable"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    audioManager.adjustStreamVolume(
                        AudioManager.STREAM_RING,
                        if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                        0
                    )
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.setStreamMute(AudioManager.STREAM_RING, mute)
                }
                if (mute) "Executed: Ring Muted" else "Executed: Ring Unmuted"
            }
        } catch (e: Exception) {
            "Sound error: ${e.message ?: "unknown"}"
        }
    }

    private fun handleDnd(context: Context, action: String): String {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(
                    if (action == "enable") NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    else NotificationManager.INTERRUPTION_FILTER_ALL
                )
                if (action == "enable") "Executed: DND Enabled" else "Executed: DND Disabled"
            } else {
                "DND skipped: grant Notification Policy access"
            }
        } catch (e: Exception) {
            "DND error: ${e.message ?: "unknown"}"
        }
    }

    private fun handleScreenshot(): String {
        val service = MacroAccessibilityService.instance
            ?: return "Screenshot skipped: enable service in Settings → Accessibility"
        return if (service.takeGlobalScreenshot()) {
            "Executed: Screenshot captured"
        } else {
            "Screenshot failed on this OS version"
        }
    }

    private fun openSystemSettings(context: Context, action: String, logMsg: String): String {
        return try {
            val i = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(i)
            logMsg
        } catch (e: Exception) {
            "Failed to open settings: ${e.message ?: "unknown"}"
        }
    }

    private fun rescheduleNextDay(context: Context, originalIntent: Intent, taskId: Int) {
        val nextIntent = Intent(context, TaskReceiver::class.java).apply { putExtras(originalIntent) }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(context, taskId, nextIntent, flags)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nextTrigger = System.currentTimeMillis() + ONE_DAY_MS
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTrigger, pi)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, nextTrigger, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, nextTrigger, pi)
        }
    }

    private fun appendSectionLog(context: Context, targetKey: String, message: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_LOGS_PREFIX + targetKey
        val existing = JSONArray(prefs.getString(key, "[]") ?: "[]")
        val updated = JSONArray()
        val timeFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        updated.put("[${timeFormat.format(Date())}]$message")
        for (i in 0 until minOf(existing.length(), MAX_LOGS_PER_SECTION - 1)) {
            updated.put(existing.getString(i))
        }
        prefs.edit().putString(key, updated.toString()).apply()
    }
}