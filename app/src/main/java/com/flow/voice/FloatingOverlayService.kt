package com.flow.voice

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.MediaRecorder
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class FloatingOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: TextView
    private var recorder: MediaRecorder? = null
    private var audioFile: File? = null
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val client = OkHttpClient()

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        val channelId = "wispr_flow_channel"
        val channel = NotificationChannel(channelId, "WisprFlow Mic", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("WisprFlow Ready")
            .setContentText("Hold floating mic bubble to dictate")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        startForeground(1, notification)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        bubbleView = TextView(this).apply {
            text = "🎙️"
            textSize = 24f
            gravity = Gravity.CENTER
            setPadding(36, 36, 36, 36)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E1E2E"))
                setStroke(4, Color.parseColor("#89B4FA"))
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = 40
            y = 200
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    startRecording()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (initialTouchX - event.rawX).toInt()
                    val dy = (initialTouchY - event.rawY).toInt()
                    if (Math.abs(dx) > 15 || Math.abs(dy) > 15) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(bubbleView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    stopRecordingAndProcess()
                    true
                }
                else -> false
            }
        }

        windowManager.addView(bubbleView, params)
    }

    private fun startRecording() {
        try {
            audioFile = File(cacheDir, "dictation.m4a")
            recorder = MediaRecorder(this).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16000)
                setOutputFile(audioFile!!.absolutePath)
                prepare()
                start()
            }
            bubbleView.text = "🔴"
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun stopRecordingAndProcess() {
        try {
            recorder?.stop()
            recorder?.release()
            recorder = null
            bubbleView.text = "⏳"

            val file = audioFile ?: return
            val apiKey = getSharedPreferences("flow_prefs", Context.MODE_PRIVATE).getString("groq_key", "") ?: ""
            if (apiKey.isEmpty()) {
                Toast.makeText(this, "Set Groq API key in WisprFlow app first", Toast.LENGTH_SHORT).show()
                bubbleView.text = "🎙️"
                return
            }

            serviceScope.launch {
                val polishedText = transcribeAndClean(file, apiKey)
                withContext(Dispatchers.Main) {
                    bubbleView.text = "🎙️"
                    if (polishedText.isNotEmpty()) {
                        val injected = TextInjectorService.injectText(polishedText)
                        if (!injected) {
                            val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("WisprFlow", polishedText))
                            Toast.makeText(this@FloatingOverlayService, "Copied to clipboard!", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            bubbleView.text = "🎙️"
        }
    }

    private fun transcribeAndClean(file: File, apiKey: String): String {
        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "dictation.m4a", file.asRequestBody("audio/m4a".toMediaType()))
            .addFormDataPart("model", "whisper-large-v3-turbo")
            .addFormDataPart("response_format", "json")
            .build()

        val sttRequest = Request.Builder()
            .url("https://api.groq.com/openai/v1/audio/transcriptions")
            .header("Authorization", "Bearer $apiKey")
            .post(requestBody)
            .build()

        val rawTranscript = client.newCall(sttRequest).execute().use { resp ->
            if (!resp.isSuccessful) return ""
            JSONObject(resp.body?.string() ?: "{}").optString("text", "").trim()
        }

        if (rawTranscript.isEmpty()) return ""

        val systemPrompt = "You are a real-time dictation cleaner. Remove filler words (um, uh, like), fix punctuation/grammar, apply self-corrections (e.g. 'at 2 actually 3' -> 'at 3'), and output ONLY the final ready-to-send text without quotes."
        val jsonPayload = JSONObject().apply {
            put("model", "llama-3.1-8b-instant")
            put("temperature", 0.1)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", rawTranscript))
            })
        }

        val llmRequest = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(jsonPayload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return client.newCall(llmRequest).execute().use { resp ->
            if (!resp.isSuccessful) return rawTranscript
            val choices = JSONObject(resp.body?.string() ?: "{}").optJSONArray("choices")
            choices?.getJSONObject(0)?.getJSONObject("message")?.optString("content", rawTranscript)?.trim() ?: rawTranscript
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        windowManager.removeView(bubbleView)
        serviceScope.cancel()
    }
}
