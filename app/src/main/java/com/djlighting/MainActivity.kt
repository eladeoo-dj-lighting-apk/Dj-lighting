package com.djlighting

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Color
import android.graphics.Shader
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

class MainActivity : Activity() {
    private val colors = listOf(
        0xFFFF3B70.toInt(),
        0xFF31D9FF.toInt(),
        0xFFB36BFF.toInt(),
        0xFFFFD84D.toInt(),
        0xFF42E695.toInt(),
        0xFFFF8A3D.toInt(),
        0xFF547BFF.toInt(),
        0xFFFF72D2.toInt()
    )
    private val colorNames = listOf("PINK", "CYAN", "VIOLET", "GOLD", "MINT", "ORANGE", "BLUE", "ROSE")
    private lateinit var stage: LightStageView
    private lateinit var mainStage: LightStageView
    private lateinit var syncButton: Button
    private lateinit var flashButton: Button
    private lateinit var status: TextView
    private var selectedColor = 0
    private var selectedMode = LightMode.SPOTS
    private var syncEnabled = false
    private var flashEnabled = false
    private var torchCameraId: String? = null
    private var torchOn = false
    private var lastStrobePulseAt = Long.MIN_VALUE
    private var manualFlashPending = false
    private var audioLevel = 0f
    private var audioMeter: AudioMeter? = null
    private val handler = Handler(Looper.getMainLooper())
    private val strobePulse = object : Runnable {
        override fun run() {
            if (!flashEnabled || syncEnabled) return
            triggerStrobePulse(requireFlash = true)
            handler.postDelayed(this, FLASH_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF090B14.toInt()
        window.navigationBarColor = 0xFF090B14.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(16))
            setBackgroundColor(0xFF090B14.toInt())
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }

        root.addView(label("DJ LIGHTING", 26, 0xFFFFFFFF.toInt(), true))
        root.addView(label("Turn the room into your dance floor", 14, 0xFF9BA3B8.toInt()))
        stage = LightStageView(this, colors).apply {
            setColor(colors[selectedColor])
            setMode(selectedMode)
        }
        mainStage = stage
        root.addView(stage, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(260)
        ).apply { topMargin = dp(18); bottomMargin = dp(18) })

        root.addView(sectionTitle("LIGHT STYLE"))
        val modeRow = row()
        LightMode.entries.forEach { mode ->
            val button = Button(this).apply {
                text = mode.title
                isAllCaps = false
                setOnClickListener {
                    selectedMode = mode
                    stage.setMode(mode)
                    updateModeButtons()
                    if (mode == LightMode.STROBE) enableFlash(true)
                }
            }
            modeButtons[mode] = button
            modeRow.addView(button, weightedParams())
        }
        root.addView(modeRow)
        updateModeButtons()
        val fullscreenButton = Button(this).apply {
            text = "OPEN FULLSCREEN BEAMS"
            isAllCaps = false
            setOnClickListener { showFullscreenBeams() }
        }
        root.addView(fullscreenButton, fullWidthParams(top = 8))

        root.addView(sectionTitle("COLOR", top = 14))
        val colorRow = row()
        colors.indices.forEach { index ->
            val button = Button(this).apply {
                text = colorNames[index]
                isAllCaps = false
                setOnClickListener {
                    selectedColor = index
                    stage.setColor(colors[index])
                    stage.useSingleColor()
                    updateColorButtons()
                }
            }
            colorButtons.add(button)
            colorRow.addView(button, weightedParams())
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(colorRow)
        })
        updateColorButtons()

        root.addView(sectionTitle("MUSIC SYNC", top = 18))
        root.addView(label(
            "Listens through your microphone and reacts to the beat. Keep the phone near the speaker.",
            13, 0xFF9BA3B8.toInt()
        ))
        syncButton = Button(this).apply {
            text = "START MUSIC SYNC"
            isAllCaps = false
            setOnClickListener { toggleSync() }
        }
        root.addView(syncButton, fullWidthParams(top = 8))

        root.addView(sectionTitle("PHONE FLASH", top = 18))
        root.addView(label(
            "Uses your camera flash. Strobe is limited to 2 flashes per second. Flashing lights may trigger seizures; do not use around people who are photosensitive.",
            13, 0xFFFFC56B.toInt()
        ))
        flashButton = Button(this).apply {
            text = "ENABLE FLASH STROBE"
            isAllCaps = false
            setOnClickListener { enableFlash(!flashEnabled) }
        }
        root.addView(flashButton, fullWidthParams(top = 8))

        status = label("READY  •  Choose a style and start the lights", 13, 0xFF9BA3B8.toInt())
        root.addView(status, fullWidthParams(top = 12))
        setContentView(scroll)
    }

    private val modeButtons = mutableMapOf<LightMode, Button>()
    private val colorButtons = mutableListOf<Button>()

    private fun toggleSync() {
        if (syncEnabled) {
            stopSync()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
        } else {
            startSync()
        }
    }

    private fun startSync() {
        if (syncEnabled) return
        try {
            val meter = AudioMeter(
                onLevel = { level ->
                    runOnUiThread {
                        if (syncEnabled) {
                            audioLevel = level
                            stage.setAudioLevel(level)
                            if (stage !== mainStage) mainStage.setAudioLevel(level)
                        }
                    }
                },
                onBeat = { bpm ->
                    runOnUiThread {
                        if (syncEnabled) {
                            val activeMask = randomBeamMask()
                            stage.setBpm(bpm)
                            stage.onMusicBeat(activeMask)
                            if (stage !== mainStage) {
                                mainStage.setBpm(bpm)
                                mainStage.onMusicBeat(activeMask)
                            }
                            status.text = "LISTENING  •  ${bpm.toInt()} BPM"
                            if (flashEnabled || selectedMode == LightMode.STROBE) {
                                triggerStrobePulse(requireFlash = flashEnabled)
                            }
                        }
                    }
                },
                onError = { error ->
                    runOnUiThread {
                        if (syncEnabled) {
                            stopSync()
                            Toast.makeText(
                                this, "Music sync stopped: ${error.message ?: "microphone error"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            )
            audioMeter = meter
            meter.start()
            syncEnabled = true
            syncButton.text = "STOP MUSIC SYNC"
            status.text = "LISTENING  •  Music sync is active"
            if (flashEnabled) handler.removeCallbacks(strobePulse)
        } catch (error: Exception) {
            audioMeter?.stop()
            audioMeter = null
            Toast.makeText(this, "Microphone could not start: ${error.message ?: "unavailable"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopSync() {
        syncEnabled = false
        audioMeter?.stop()
        audioMeter = null
        syncButton.text = "START MUSIC SYNC"
        audioLevel = 0f
        stage.setAudioLevel(0f)
        mainStage.setAudioLevel(0f)
        if (flashEnabled) handler.post(strobePulse)
        status.text = "READY  •  Choose a style and start the lights"
    }

    private fun enableFlash(enabled: Boolean) {
        if (enabled == flashEnabled) return
        if (enabled && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            return
        }
        if (enabled) {
            try {
                if (!prepareCameraFlash()) {
                    return
                }
                flashEnabled = true
                flashButton.text = "STOP FLASH STROBE"
                if (!syncEnabled) handler.post(strobePulse)
                status.text = "FLASH STROBE ON  •  Tap to stop"
            } catch (error: Exception) {
                Toast.makeText(this, "Could not access the camera flash: ${error.message ?: "unavailable"}", Toast.LENGTH_LONG).show()
            }
        } else {
            flashEnabled = false
            handler.removeCallbacks(strobePulse)
            setTorch(false)
            flashButton.text = "ENABLE FLASH STROBE"
            if (selectedMode == LightMode.STROBE) {
                selectedMode = LightMode.SPOTS
                stage.setMode(selectedMode)
                updateModeButtons()
            }
            status.text = if (syncEnabled) "LISTENING  •  Music sync is active" else "READY  •  Choose a style and start the lights"
        }
    }

    private fun triggerStrobePulse(requireFlash: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (lastStrobePulseAt != Long.MIN_VALUE && now - lastStrobePulseAt < FLASH_INTERVAL_MS) return
        lastStrobePulseAt = now
        stage.flashBeat()
        if (!requireFlash) return
        if (!prepareCameraFlash()) {
            if (flashEnabled) enableFlash(false)
            return
        }
        setTorch(true)
        handler.postDelayed({ setTorch(false) }, 100L)
    }

    private fun flashOnce() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            manualFlashPending = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA_MANUAL)
            return
        }
        triggerStrobePulse(requireFlash = true)
    }

    private fun prepareCameraFlash(): Boolean {
        if (torchCameraId != null) return true
        return try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            torchCameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (torchCameraId == null) {
                Toast.makeText(this, "This device has no camera flash", Toast.LENGTH_LONG).show()
                false
            } else true
        } catch (error: Exception) {
            Toast.makeText(this, "Could not access the camera flash: ${error.message ?: "unavailable"}", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun setTorch(on: Boolean) {
        val id = torchCameraId ?: return
        if (torchOn == on) return
        try {
            (getSystemService(Context.CAMERA_SERVICE) as CameraManager).setTorchMode(id, on)
            torchOn = on
        } catch (error: Exception) {
            Toast.makeText(this, "Flashlight error: ${error.message ?: "unavailable"}", Toast.LENGTH_SHORT).show()
            enableFlash(false)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQUEST_AUDIO -> if (granted) startSync() else
                Toast.makeText(this, "Microphone permission is needed for music sync", Toast.LENGTH_LONG).show()
            REQUEST_CAMERA -> if (granted) enableFlash(true) else
                Toast.makeText(this, "Camera permission is needed to use the phone flash", Toast.LENGTH_LONG).show()
            REQUEST_CAMERA_MANUAL -> {
                val wasPending = manualFlashPending
                manualFlashPending = false
                if (granted && wasPending) flashOnce() else if (!granted) {
                    Toast.makeText(this, "Camera permission is needed for a manual flash", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onPause() {
        handler.removeCallbacks(strobePulse)
        setTorch(false)
        if (syncEnabled) {
            syncEnabled = false
            audioMeter?.stop()
            audioMeter = null
            audioLevel = 0f
            stage.setAudioLevel(0f)
            mainStage.setAudioLevel(0f)
            if (::syncButton.isInitialized) syncButton.text = "START MUSIC SYNC"
        }
        if (flashEnabled) {
            flashEnabled = false
            if (::flashButton.isInitialized) flashButton.text = "ENABLE FLASH STROBE"
        }
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        audioMeter?.stop()
        setTorch(false)
        super.onDestroy()
    }

    private fun updateModeButtons() {
        modeButtons.forEach { (mode, button) ->
            button.setBackgroundColor(if (mode == selectedMode) 0xFF7C4DFF.toInt() else 0xFF202438.toInt())
            button.setTextColor(0xFFFFFFFF.toInt())
        }
    }

    private fun updateColorButtons() {
        colorButtons.forEachIndexed { index, button ->
            button.setBackgroundColor(colors[index])
            button.setTextColor(0xFFFFFFFF.toInt())
            button.alpha = if (index == selectedColor) 1f else 0.58f
        }
    }

    private fun randomBeamMask(): Int {
        var mask = (0 until BEAM_COUNT).fold(0) { result, index ->
            if (kotlin.random.Random.nextBoolean()) result or (1 shl index) else result
        }
        while (Integer.bitCount(mask) < 2) {
            mask = mask or (1 shl kotlin.random.Random.nextInt(BEAM_COUNT))
        }
        return mask
    }

    private fun showFullscreenBeams() {
        selectedMode = LightMode.BEAMS
        stage.setMode(selectedMode)
        mainStage.setMode(selectedMode)
        updateModeButtons()

        val fullscreenStage = LightStageView(this, colors).apply {
            setColor(colors[selectedColor])
            setMode(LightMode.BEAMS)
            setAudioLevel(if (syncEnabled) audioLevel else 0f)
        }
        stage = fullscreenStage

        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val frame = FrameLayout(this).apply {
            setBackgroundColor(0xFF080A12.toInt())
            addView(fullscreenStage, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(18))
            setBackgroundColor(0xD9181B29.toInt())
        }
        val colorScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val fullscreenColors = row()
        colors.indices.forEach { index ->
            val button = Button(this).apply {
                text = colorNames[index]
                isAllCaps = false
                setBackgroundColor(colors[index])
                setTextColor(Color.WHITE)
                setOnClickListener {
                    selectedColor = index
                    fullscreenStage.setColor(colors[index])
                    mainStage.setColor(colors[index])
                    fullscreenStage.useSingleColor()
                    mainStage.useSingleColor()
                    updateColorButtons()
                }
            }
            fullscreenColors.addView(button, LinearLayout.LayoutParams(dp(96), dp(48)).apply {
                marginEnd = dp(6)
            })
        }
        colorScroll.addView(fullscreenColors)
        controls.addView(colorScroll)

        val actions = row().apply { setPadding(0, dp(6), 0, 0) }
        val randomButton = Button(this).apply {
            text = "RANDOM"
            isAllCaps = false
            setOnClickListener {
                fullscreenStage.enableRandomColors()
                mainStage.enableRandomColors()
            }
        }
        val rainbowButton = Button(this).apply {
            text = "RAINBOW: OFF"
            isAllCaps = false
            setOnClickListener {
                val enabled = fullscreenStage.toggleRainbow()
                mainStage.toggleRainbow()
                text = if (enabled) "RAINBOW: ON" else "RAINBOW: OFF"
            }
        }
        val flashOnceButton = Button(this).apply {
            text = "STROBE ONCE"
            isAllCaps = false
            setOnClickListener { flashOnce() }
        }
        actions.addView(randomButton, weightedParams())
        actions.addView(rainbowButton, weightedParams())
        actions.addView(flashOnceButton, weightedParams())
        controls.addView(actions)
        frame.addView(controls, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))

        val closeButton = Button(this).apply {
            text = "EXIT"
            isAllCaps = false
            setOnClickListener { dialog.dismiss() }
        }
        frame.addView(closeButton, FrameLayout.LayoutParams(dp(88), dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(18)
            marginEnd = dp(12)
        })
        dialog.setContentView(frame)
        dialog.setOnDismissListener {
            stage = mainStage
            mainStage.setAudioLevel(if (syncEnabled) audioLevel else 0f)
        }
        dialog.show()
        dialog.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )
        dialog.window?.decorView?.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun sectionTitle(text: String, top: Int = 0) = label(text, 13, 0xFFE0E4F0.toInt(), true).apply {
        setPadding(0, dp(top), 0, dp(4))
    }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun weightedParams() = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
        marginEnd = dp(4)
    }

    private fun fullWidthParams(top: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
    ).apply { topMargin = dp(top) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_AUDIO = 10
        private const val REQUEST_CAMERA = 11
        private const val REQUEST_CAMERA_MANUAL = 12
        private const val FLASH_INTERVAL_MS = 500L
        private const val BEAM_COUNT = 6
    }
}

private enum class LightMode(val title: String) {
    SPOTS("Spots"),
    BEAMS("Beams"),
    STROBE("Strobe")
}

private class AudioMeter(
    private val onLevel: (Float) -> Unit,
    private val onBeat: (Float) -> Unit,
    private val onError: (Exception) -> Unit
) {
    @Volatile private var running = false
    private var recorder: AudioRecord? = null
    private var worker: Thread? = null

    fun start() {
        val sampleRate = 44100
        val minimum = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minimum <= 0) error("Audio recording is not supported")
        val audio = AudioRecord(
            MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, max(minimum, 4096)
        )
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            error("Audio recorder did not initialize")
        }
        recorder = audio
        audio.startRecording()
        running = true
        worker = Thread({
            val buffer = ShortArray(max(minimum / 2, 2048))
            var average = 0.015f
            var previous = 0f
            var lastBeat = 0L
            var bpm = 120f
            try {
                while (running) {
                    val count = audio.read(buffer, 0, buffer.size)
                    if (count < 0) error("Audio input read failed ($count)")
                    if (count == 0) continue
                    var sum = 0.0
                    for (i in 0 until count) {
                        val sample = buffer[i] / 32768.0
                        sum += sample * sample
                    }
                    val rms = sqrt(sum / count).toFloat()
                    average = average * 0.94f + rms * 0.06f
                    onLevel((rms * 7f).coerceIn(0f, 1f))
                    val now = System.currentTimeMillis()
                    if (rms > max(0.045f, average * 1.65f) && rms > previous * 1.25f && now - lastBeat > 260L) {
                        val interval = now - lastBeat
                        if (lastBeat != 0L && interval in 300L..1500L) {
                            val detectedBpm = (60_000f / interval).coerceIn(60f, 180f)
                            bpm = bpm * 0.7f + detectedBpm * 0.3f
                        }
                        lastBeat = now
                        onBeat(bpm)
                    }
                    previous = rms
                }
            } catch (error: Exception) {
                if (running) {
                    running = false
                    onError(error)
                }
            }
        }, "dj-light-audio-meter").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        try {
            recorder?.stop()
        } catch (_: IllegalStateException) {
        }
        worker?.join(500)
        recorder?.release()
        recorder = null
        worker = null
    }
}

private class LightStageView(context: Context, private val palette: List<Int>) : View(context) {
    private companion object {
        const val BEAM_COUNT = 6
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var color = 0xFFFF3B70.toInt()
    private var mode = LightMode.SPOTS
    private var level = 0f
    private var beatUntil = 0L
    private var randomColors = false
    private var rainbow = false
    private var bpm = 120f
    private val beamColors = IntArray(BEAM_COUNT) { color }
    private val beamActive = BooleanArray(BEAM_COUNT) { true }

    init {
        setBackgroundColor(0xFF111525.toInt())
    }

    fun setColor(value: Int) {
        color = value
        beamColors.fill(value)
        invalidate()
    }

    fun useSingleColor() {
        randomColors = false
        rainbow = false
        beamColors.fill(color)
        invalidate()
    }

    fun enableRandomColors() {
        rainbow = false
        randomColors = true
        for (i in beamColors.indices) beamColors[i] = palette.random()
        invalidate()
    }

    fun toggleRainbow(): Boolean {
        rainbow = !rainbow
        randomColors = false
        invalidate()
        return rainbow
    }

    fun setMode(value: LightMode) {
        mode = value
        invalidate()
    }

    fun setAudioLevel(value: Float) {
        level = value
        invalidate()
    }

    fun flashBeat() {
        beatUntil = System.currentTimeMillis() + 100L
        invalidate()
    }

    fun setBpm(value: Float) {
        bpm = value.coerceIn(60f, 180f)
    }

    fun onMusicBeat(activeMask: Int) {
        for (index in beamActive.indices) {
            beamActive[index] = activeMask and (1 shl index) != 0
        }
        beatUntil = System.currentTimeMillis() + 120L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val time = System.currentTimeMillis()
        canvas.drawColor(0xFF111525.toInt())
        val energy = if (time < beatUntil) 1f else max(0.16f, level)
        val rainbowColors = if (rainbow) IntArray(beamColors.size) { index ->
            Color.HSVToColor(floatArrayOf(
                ((time / 18L + index * 75L) % 360L).toFloat(),
                0.88f, 1f
            ))
        } else null
        if (mode == LightMode.STROBE && time < beatUntil) {
            canvas.drawColor(color)
        }
        val beatPeriod = 60_000f / bpm
        val movementPhase = time / beatPeriod * (Math.PI.toFloat() / 2f)
        for (i in beamColors.indices) {
            if (!beamActive[i]) continue
            val beamColor = rainbowColors?.get(i) ?: if (randomColors) beamColors[i] else color
            val phase = movementPhase + i * 1.05f
            val baseX = w * (i + 1f) / (BEAM_COUNT + 1f)
            val x = baseX + sin(phase).toFloat() * w * 0.055f
            paint.color = beamColor
            paint.alpha = (28 + 74 * energy).toInt().coerceIn(0, 130)
            paint.style = Paint.Style.FILL
            when (mode) {
                LightMode.SPOTS -> {
                    val radius = w * (0.12f + (i % 2) * 0.04f)
                    paint.shader = RadialGradient(
                        x, h * 0.72f, radius,
                        intArrayOf(beamColor and 0x00FFFFFF or (0xB0000000.toInt()), beamColor and 0x00FFFFFF),
                        null, Shader.TileMode.CLAMP
                    )
                    canvas.drawOval(x - radius, h * 0.58f, x + radius, h * 0.86f, paint)
                    paint.shader = null
                }
                LightMode.BEAMS, LightMode.STROBE -> {
                    val sway = sin(phase).toFloat() * w * 0.11f
                    val path = Path().apply {
                        moveTo(x - 4f, 0f)
                        lineTo(x + sway - w * 0.075f, h * 0.84f)
                        lineTo(x + sway + w * 0.075f, h * 0.84f)
                        lineTo(x + 4f, 0f)
                        close()
                    }
                    paint.alpha = (24 + 62 * energy).toInt().coerceIn(0, 110)
                    canvas.drawPath(path, paint)
                    paint.alpha = (75 + 75 * energy).toInt().coerceIn(0, 180)
                    canvas.drawCircle(x + sway, h * 0.82f, w * 0.035f, paint)
                }
            }
        }
        drawDanceFloor(canvas, w, h, energy, rainbowColors)
        if (level > 0.12f && mode != LightMode.STROBE) beatUntil = time + 90
        postInvalidateDelayed(33L)
    }

    private fun drawDanceFloor(canvas: Canvas, width: Float, height: Float, energy: Float, rainbowColors: IntArray?) {
        val floorTop = height * 0.86f
        paint.shader = null
        paint.style = Paint.Style.FILL
        for (index in 0 until 5) {
            val beamIndex = (index + 1) % BEAM_COUNT
            if (!beamActive[beamIndex]) continue
            val floorColor = rainbowColors?.get(beamIndex)
                ?: if (randomColors) beamColors[beamIndex] else color
            val x = width * (0.12f + index * 0.19f)
            val y = floorTop + (index % 2) * height * 0.045f
            val radius = width * (0.022f + if (index % 2 == 0) 0.006f else 0f)
            paint.color = floorColor
            paint.alpha = (55 + 90 * energy).toInt().coerceIn(0, 170)
            when (index % 3) {
                0 -> canvas.drawCircle(x, y, radius, paint)
                1 -> {
                    val diamond = Path().apply {
                        moveTo(x, y - radius)
                        lineTo(x + radius, y)
                        lineTo(x, y + radius)
                        lineTo(x - radius, y)
                        close()
                    }
                    canvas.drawPath(diamond, paint)
                }
                else -> {
                    val triangle = Path().apply {
                        moveTo(x, y - radius)
                        lineTo(x + radius, y + radius)
                        lineTo(x - radius, y + radius)
                        close()
                    }
                    canvas.drawPath(triangle, paint)
                }
            }
        }
    }
}
