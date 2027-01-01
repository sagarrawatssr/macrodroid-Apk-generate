package com.simple.macro

import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver


import android.app.AlarmManager
import android.app.PendingIntent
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
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    enum class TargetSetting(val key: String, val displayName: String, val isRestricted: Boolean) {
        INTERNET("internet", "Internet", true),
        HOTSPOT("hotspot", "Hotspot", true),
        LOCATION("location", "Location", true),
        BLUETOOTH("bluetooth", "Bluetooth", false),
        SOUND("sound", "Sound", false),
        DND("dnd", "DND", false);

        companion object {
            fun fromKey(key: String): TargetSetting =
                entries.firstOrNull { it.key == key } ?: BLUETOOTH
        }
    }

    enum class ActionType(val key: String, val displayName: String) {
        ENABLE("enable", "Enable"),
        DISABLE("disable", "Disable"),
        SET_VOLUME("set_volume", "Set Volume");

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

    // Current Selection State
    private var selectedTarget: TargetSetting = TargetSetting.BLUETOOTH
    private var selectedAction: ActionType? = ActionType.DISABLE
    private var selectedVolumeStream: VolumeStream = VolumeStream.MEDIA
    private var selectedVolumePercent: Int = 50

    // UI References
    private lateinit var tvSelectedTargetBadge: TextView
    private lateinit var targetButtons: List<Pair<TargetSetting, MaterialButton>>
    private lateinit var layoutActionSection: LinearLayout
    private lateinit var btnActionEnable: MaterialButton
    private lateinit var btnActionDisable: MaterialButton
    private lateinit var tvActionRestrictionNotice: TextView

    // Custom Volume Panel
    private lateinit var layoutVolumeControl: LinearLayout
    private lateinit var btnStreamMedia: MaterialButton
    private lateinit var btnStreamRing: MaterialButton
    private lateinit var btnStreamAlarm: MaterialButton
    private lateinit var seekVolume: SeekBar
    private lateinit var tvVolumePercent: TextView

    // Delay & Repeat
    private lateinit var etHours: EditText
    private lateinit var etMinutes: EditText
    private lateinit var etSeconds: EditText
    private lateinit var cbRepeatDaily: CheckBox
    private lateinit var btnScheduleTask: MaterialButton
    private lateinit var btnClearAll: MaterialButton
    private lateinit var tvEmptyState: TextView
    private lateinit var rvTasks: RecyclerView

    // Section Logs (max 6 per target)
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
                        val nextTime = t.triggerAtMillis + ONE_DAY_MS
                        val nextTask = t.copy(triggerAtMillis = nextTime)
                        tasks[tasks.indexOf(t)] = nextTask
                        scheduleSystemAlarm(nextTask)
                        appendSectionLog(t.target, "Executed & repeated (+24h): ${t.logText}")
                    } else {
                        tasks.remove(t)
                        appendSectionLog(t.target, "Triggered: ${t.logText}")
                    }
                }
                saveTasks()
                renderSectionLogs(selectedTarget)
            }
            taskAdapter.notifyDataSetChanged()
            updateEmptyState()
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
        setupQuickTemplates()
        setupRecyclerView()

        loadTasks()
        selectTarget(TargetSetting.BLUETOOTH)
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
            TargetSetting.INTERNET to findViewById(R.id.btnTargetInternet),
            TargetSetting.HOTSPOT to findViewById(R.id.btnTargetHotspot),
            TargetSetting.LOCATION to findViewById(R.id.btnTargetLocation),
            TargetSetting.BLUETOOTH to findViewById(R.id.btnTargetBluetooth),
            TargetSetting.SOUND to findViewById(R.id.btnTargetSound),
            TargetSetting.DND to findViewById(R.id.btnTargetDnd)
        )

        layoutActionSection = findViewById(R.id.layoutActionSection)
        btnActionEnable = findViewById(R.id.btnActionEnable)
        btnActionDisable = findViewById(R.id.btnActionDisable)
        tvActionRestrictionNotice = findViewById(R.id.tvActionRestrictionNotice)

        layoutVolumeControl = findViewById(R.id.layoutVolumeControl)
        btnStreamMedia = findViewById(R.id.btnStreamMedia)
        btnStreamRing = findViewById(R.id.btnStreamRing)
        btnStreamAlarm = findViewById(R.id.btnStreamAlarm)
        seekVolume = findViewById(R.id.seekVolume)
        tvVolumePercent = findViewById(R.id.tvVolumePercent)

        etHours = findViewById(R.id.etHours)
        etMinutes = findViewById(R.id.etMinutes)
        etSeconds = findViewById(R.id.etSeconds)
        cbRepeatDaily = findViewById(R.id.cbRepeatDaily)

        btnScheduleTask = findViewById(R.id.btnScheduleTask)
        btnClearAll = findViewById(R.id.btnClearAll)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        rvTasks = findViewById(R.id.rvTasks)

        tvSectionLogsHeader = findViewById(R.id.tvSectionLogsHeader)
        tvSectionLogsBody = findViewById(R.id.tvSectionLogsBody)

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
            if (!selectedTarget.isRestricted) {
                selectedAction = ActionType.ENABLE
                updateActionButtonsUi()
            }
        }
        btnActionDisable.setOnClickListener {
            if (!selectedTarget.isRestricted) {
                selectedAction = ActionType.DISABLE
                updateActionButtonsUi()
            }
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
            btn.strokeColor = ColorStateList.valueOf(
                Color.parseColor(if (active) "#3B82F6" else "#334155")
            )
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

    private fun setupQuickTemplates() {
        findViewById<MaterialButton>(R.id.btnTplSleepMute).setOnClickListener {
            selectTarget(TargetSetting.SOUND)
            selectedVolumeStream = VolumeStream.RING
            selectedVolumePercent = 0
            seekVolume.progress = 0
            updateVolumeStreamButtons()
            setDelayInputs(0, 1, 0)
            cbRepeatDaily.isChecked = true
            Toast.makeText(this, "Template loaded: Sleep Mute (Ring 0%)", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnTplMorningMedia).setOnClickListener {
            selectTarget(TargetSetting.SOUND)
            selectedVolumeStream = VolumeStream.MEDIA
            selectedVolumePercent = 70
            seekVolume.progress = 70
            updateVolumeStreamButtons()
            setDelayInputs(0, 1, 0)
            cbRepeatDaily.isChecked = false
            Toast.makeText(this, "Template loaded: Morning Media (70%)", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnTplBtSaver).setOnClickListener {
            selectTarget(TargetSetting.BLUETOOTH)
            selectedAction = ActionType.DISABLE
            updateActionButtonsUi()
            setDelayInputs(0, 30, 0)
            cbRepeatDaily.isChecked = false
            Toast.makeText(this, "Template loaded: BT Off in 30m", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setDelayInputs(hours: Int, minutes: Int, seconds: Int) {
        etHours.setText(if (hours > 0) hours.toString() else "")
        etMinutes.setText(if (minutes > 0) minutes.toString() else "")
        etSeconds.setText(if (seconds > 0) seconds.toString() else "")
    }

    private fun setupRecyclerView() {
        taskAdapter = TaskAdapter(tasks) { task -> cancelTask(task) }
        rvTasks.layoutManager = LinearLayoutManager(this)
        rvTasks.adapter = taskAdapter
    }

    private fun selectTarget(target: TargetSetting) {
        selectedTarget = target
        tvSelectedTargetBadge.text = if (target.isRestricted) {
            "Selected: ${target.displayName} (Locked)"
        } else {
            "Selected: ${target.displayName}"
        }

        for ((setting, button) in targetButtons) {
            val isCurrent = setting == selectedTarget
            if (isCurrent) {
                button.strokeWidth = dpToPx(2)
                button.strokeColor = ColorStateList.valueOf(
                    Color.parseColor(if (setting.isRestricted) "#F59E0B" else "#3B82F6")
                )
                button.setBackgroundColor(
                    Color.parseColor(if (setting.isRestricted) "#2A1F0B" else "#1D283A")
                )
                button.setTextColor(Color.WHITE)
            } else {
                button.strokeWidth = dpToPx(1)
                button.strokeColor = ColorStateList.valueOf(Color.parseColor("#334155"))
                button.setBackgroundColor(Color.parseColor("#0F172A"))
                button.setTextColor(Color.parseColor("#94A3B8"))
            }
        }

        val isSound = target == TargetSetting.SOUND
        layoutVolumeControl.visibility = if (isSound) View.VISIBLE else View.GONE
        layoutActionSection.visibility = if (isSound) View.GONE else View.VISIBLE

        if (target.isRestricted) {
            selectedAction = null
            btnActionEnable.isEnabled = false
            btnActionDisable.isEnabled = false
            btnActionEnable.alpha = 0.35f
            btnActionDisable.alpha = 0.35f
            btnScheduleTask.isEnabled = false
            btnScheduleTask.alpha = 0.5f

            tvActionRestrictionNotice.visibility = View.VISIBLE
            tvActionRestrictionNotice.text =
                "${target.displayName} cannot be enabled or disabled automatically on this Android version."
        } else {
            btnActionEnable.isEnabled = true
            btnActionDisable.isEnabled = true
            btnActionEnable.alpha = 1.0f
            btnActionDisable.alpha = 1.0f
            btnScheduleTask.isEnabled = true
            btnScheduleTask.alpha = 1.0f
            tvActionRestrictionNotice.visibility = View.GONE

            if (isSound) {
                selectedAction = ActionType.SET_VOLUME
            } else if (selectedAction == null || selectedAction == ActionType.SET_VOLUME) {
                selectedAction = ActionType.DISABLE
            }
        }

        updateActionButtonsUi()
        renderSectionLogs(target)
    }

private fun updateActionButtonsUi() {
        if (selectedTarget.isRestricted || selectedTarget == TargetSetting.SOUND) return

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
        if (selectedTarget.isRestricted) {
            Toast.makeText(
                this,
                "${selectedTarget.displayName} is restricted and cannot be toggled.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val action = if (selectedTarget == TargetSetting.SOUND) ActionType.SET_VOLUME
        else (selectedAction ?: return)

        val hours = etHours.text.toString().toLongOrNull() ?: 0L
        val minutes = etMinutes.text.toString().toLongOrNull() ?: 0L
        val seconds = etSeconds.text.toString().toLongOrNull() ?: 0L
        val delayMillis = ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L

        if (delayMillis <= 0L) {
            Toast.makeText(this, "Enter a delay greater than 0 seconds.", Toast.LENGTH_SHORT).show()
            return
        }

        val triggerAt = System.currentTimeMillis() + delayMillis
        val taskId = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        val repeatDaily = cbRepeatDaily.isChecked
        val formattedDelay = formatDuration(delayMillis)

        val description = if (action == ActionType.SET_VOLUME) {
            "${selectedVolumeStream.displayName} Vol → $selectedVolumePercent% (in $formattedDelay${if (repeatDaily) ", daily" else ""})"
        } else {
            "${action.displayName} ${selectedTarget.displayName} (in $formattedDelay${if (repeatDaily) ", daily" else ""})"
        }

        val task = ScheduledTask(
            id = taskId,
            target = selectedTarget,
            action = action,
            triggerAtMillis = triggerAt,
            repeatDaily = repeatDaily,
            volumeStreamKey = if (action == ActionType.SET_VOLUME) selectedVolumeStream.key else "",
            volumePercent = if (action == ActionType.SET_VOLUME) selectedVolumePercent else -1,
            logText = description
        )

        scheduleSystemAlarm(task)
        tasks.add(0, task)
        saveTasks()
        appendSectionLog(selectedTarget, "Scheduled: $description")
        renderSectionLogs(selectedTarget)

        taskAdapter.notifyDataSetChanged()
        updateEmptyState()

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

        val pendingIntent = PendingIntent.getBroadcast(this, task.id, intent, flags)
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.triggerAtMillis, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, task.triggerAtMillis, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, task.triggerAtMillis, pendingIntent)
        }
    }

    private fun cancelTask(task: ScheduledTask) {
        val intent = Intent(this, TaskReceiver::class.java)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val pendingIntent = PendingIntent.getBroadcast(this, task.id, intent, flags)
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent)

        tasks.removeAll { it.id == task.id }
        saveTasks()
        appendSectionLog(task.target, "Canceled: ${task.logText}")
        if (task.target == selectedTarget) renderSectionLogs(selectedTarget)

        taskAdapter.notifyDataSetChanged()
        updateEmptyState()
        Toast.makeText(this, "Canceled ${task.target.displayName} task", Toast.LENGTH_SHORT).show()
    }

    private fun clearAllTasks() {
        tasks.toList().forEach { cancelTask(it) }
    }

    // ---- Per-section logs capped at 6 entries ----
    private fun appendSectionLog(target: TargetSetting, message: String) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_LOGS_PREFIX + target.key
        val existing = JSONArray(prefs.getString(key, "[]") ?: "[]")

        val updated = JSONArray()
        val stamped = "[${timeFormat.format(Date())}] $message"
        updated.put(stamped)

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

    private fun updateEmptyState() {
        val isEmpty = tasks.isEmpty()
        tvEmptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        btnClearAll.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun saveTasks() {
        val array = JSONArray()
        for (task in tasks) {
            val obj = JSONObject().apply {
                put("id", task.id)
                put("target", task.target.key)
                put("action", task.action.key)
                put("triggerAt", task.triggerAtMillis)
                put("repeatDaily", task.repeatDaily)
                put("volumeStream", task.volumeStreamKey)
                put("volumePercent", task.volumePercent)
                put("log", task.logText)
            }
            array.put(obj)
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
                            logText = obj.optString("log", "Active scheduled macro")
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        tasks.sortBy { it.triggerAtMillis }
        taskAdapter.notifyDataSetChanged()
        updateEmptyState()
    }

    private fun formatDuration(millis: Long): String {
        val safe = maxOf(0L, millis)
        val hours = TimeUnit.MILLISECONDS.toHours(safe)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(safe) % 60
        val seconds = TimeUnit.MILLISECONDS.toSeconds(safe) % 60
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    inner class TaskAdapter(
        private val items: List<ScheduledTask>,
        private val onCancel: (ScheduledTask) -> Unit
    ) : RecyclerView.Adapter<TaskAdapter.TaskViewHolder>() {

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
            val titlePrefix = if (item.action == ActionType.SET_VOLUME) {
                "Set ${VolumeStream.fromKey(item.volumeStreamKey).displayName} Vol ${item.volumePercent}%"
            } else {
                "${item.action.displayName} ${item.target.displayName}"
            }
            holder.tvTitle.text = if (item.repeatDaily) "$titlePrefix (Daily)" else titlePrefix
            holder.tvCountdown.text = formatDuration(remaining)
            holder.tvLog.text = item.logText
            holder.btnCancel.setOnClickListener { onCancel(item) }
        }

        override fun getItemCount(): Int = items.size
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