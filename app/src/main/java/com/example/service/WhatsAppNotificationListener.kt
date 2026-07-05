package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.RemoteInput
import com.example.data.AppDatabase
import com.example.data.AppRepository
import com.example.data.BlacklistEntity
import com.google.firebase.Firebase
import com.google.firebase.vertexai.type.content
import com.google.firebase.vertexai.vertexAI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WhatsAppNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(Dispatchers.IO)
    private lateinit var repository: AppRepository

    override fun onCreate() {
        super.onCreate()
        val db = AppDatabase.getDatabase(applicationContext)
        repository = AppRepository(db.appDao())
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val packageName = sbn.packageName
        if (packageName != "com.whatsapp" && packageName != "com.whatsapp.w4b") return

        val notification = sbn.notification
        val extras = notification.extras
        
        val title = extras.getString(Notification.EXTRA_TITLE) ?: return
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return

        // Skip group messages (usually "Group Name: Sender Name") or summary notifications
        if (title.contains(":") || title == "WhatsApp" || text.contains("new messages")) return

        Log.d("WhatsAppListener", "Received message from ${title}: ${text}")

        serviceScope.launch {
            handleIncomingMessage(title, text, notification)
        }
    }

    private suspend fun handleIncomingMessage(sender: String, message: String, notification: Notification) {
        val upperMessage = message.uppercase()
        
        // 1. Blacklist Logic
        val stopWords = listOf("STOP", "UNSUBSCRIBE", "CANCEL", "OPT OUT", "OPTOUT")
        if (stopWords.any { upperMessage.contains(it) }) {
            Log.d("WhatsAppListener", "Opt-out detected. Blacklisting $sender")
            // We use sender name/phone as the key depending on what WhatsApp provides in EXTRA_TITLE
            repository.insertBlacklist(BlacklistEntity(phone = sender, reason = "Opted-out (STOP message)"))
            return
        }

        // 2. Auto-Reply AI Logic
        // Check if auto-reply is globally enabled (e.g., read from SharedPreferences, but we'll assume it's true for now if it's a direct message during a campaign)
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        if (!prefs.getBoolean("auto_reply_enabled", false)) return

        Log.d("WhatsAppListener", "Generating AI auto-reply for $sender")
        val aiReply = generateAiReply(message)
        if (aiReply != null) {
            sendAutoReply(notification, aiReply)
        }
    }

    private suspend fun generateAiReply(userMessage: String): String? {
        return try {
            val model = Firebase.vertexAI.generativeModel("gemini-2.0-flash")
            val prompt = """
                You are a helpful customer service auto-reply bot.
                A customer just sent this message to our business WhatsApp: "$userMessage"
                Generate a short, polite, and helpful response. If they are asking a question, answer it generally or say a human will get back to them.
                Do not include placeholders. Keep it under 2 sentences.
            """.trimIndent()
            
            val response = model.generateContent(prompt)
            response.text?.trim()
        } catch (e: Exception) {
            Log.e("WhatsAppListener", "AI generation failed: ${e.message}")
            null
        }
    }

    private fun sendAutoReply(notification: Notification, replyText: String) {
        // Find the "Reply" action in the notification
        val replyAction = notification.actions?.find { action ->
            action.remoteInputs?.any { it.resultKey != null } == true
        } ?: return

        val remoteInput = replyAction.remoteInputs?.firstOrNull() ?: return

        val intent = Intent()
        val bundle = Bundle()
        bundle.putCharSequence(remoteInput.resultKey, replyText)
        RemoteInput.addResultsToIntent(replyAction.remoteInputs, intent, bundle)

        try {
            replyAction.actionIntent.send(this, 0, intent)
            Log.d("WhatsAppListener", "Auto-reply sent successfully.")
        } catch (e: PendingIntent.CanceledException) {
            Log.e("WhatsAppListener", "Failed to send auto-reply: ${e.message}")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // Not used
    }
}
