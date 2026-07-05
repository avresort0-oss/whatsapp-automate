package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.WhatsAppAutomationService
import com.example.ScrapedChat
import com.example.DeviceContact
import com.example.data.*
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import java.net.URLEncoder

class AppViewModel(
    application: Application,
    private val repository: AppRepository
) : AndroidViewModel(application) {

    // ── Database states ────────────────────────────────────────────────────────
    val templates = repository.allTemplates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val contactGroups = repository.allContactGroups.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val historyLogs = repository.allHistoryLogs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ── Navigation ────────────────────────────────────────────────────────────
    val currentTab = MutableStateFlow(0)

    // ── Campaign form states ───────────────────────────────────────────────────
    val selectedTemplate = MutableStateFlow<TemplateEntity?>(null)
    val selectedGroup = MutableStateFlow<ContactGroupEntity?>(null)
    val customNumbers = MutableStateFlow("")
    val defaultCountryCode = MutableStateFlow("+1")
    val messageInterval = MutableStateFlow(4)
    val sendMode = MutableStateFlow("SEMI") // "SEMI" or "AUTO"
    val whatsAppPackage = MutableStateFlow("AUTO") // "AUTO", "com.whatsapp", "com.whatsapp.w4b"

    // ── Anti-ban: auto-pause ───────────────────────────────────────────────────
    val autoPauseEnabled = MutableStateFlow(false)
    val autoPauseAfterCount = MutableStateFlow(10)
    val autoPauseDurationSeconds = MutableStateFlow(30)

    // ── Anti-ban: random delay ─────────────────────────────────────────────────
    val useRandomDelay = MutableStateFlow(true)
    val minDelaySeconds = MutableStateFlow(3)
    val maxDelaySeconds = MutableStateFlow(8)

    // ── Phase 1B: Gemini AI Rephrasing ─────────────────────────────────────────
    val geminiRephrasingEnabled = MutableStateFlow(false)
    /** One of: "Professional", "Warm", "Urgent", "Casual" */
    val geminiTone = MutableStateFlow("Professional")
    val isGeminiRephrasing = MutableStateFlow(false) // UI loading indicator

    // ── Phase 2B: Media Attachment ─────────────────────────────────────────────
    val selectedMediaUris = MutableStateFlow<List<Uri>>(emptyList())
    val selectedMediaMimeType = MutableStateFlow<String?>(null)
    val selectedMediaName = MutableStateFlow<String?>(null)

    // ── Phase 4: Auto Translate ────────────────────────────────────────────────
    val autoTranslateEnabled = MutableStateFlow(false)

    // ── Phase 2C: Smart Account Rotation ──────────────────────────────────────
    val smartRotationEnabled = MutableStateFlow(false)
    val rotateAfterCount = MutableStateFlow(50)

    // ── Campaign active state ──────────────────────────────────────────────────
    val isCampaignRunning = MutableStateFlow(false)
    val isCampaignPaused = MutableStateFlow(false)
    val campaignProgress = MutableStateFlow(0)
    val campaignTotal = MutableStateFlow(0)
    val currentContactName = MutableStateFlow("")
    val currentContactPhone = MutableStateFlow("")
    val campaignStatusText = MutableStateFlow("Ready")
    val campaignTargets = MutableStateFlow<List<TargetContact>>(emptyList())
    val currentContactIndex = MutableStateFlow(0)
    val campaignSuccessCount = MutableStateFlow(0)
    val campaignFailureCount = MutableStateFlow(0)

    private var campaignJob: Job? = null

    // ── Analytics ─────────────────────────────────────────────────────────────
    private val _dailyStats = MutableStateFlow<List<DailyStatRow>>(emptyList())
    val dailyStats: StateFlow<List<DailyStatRow>> = _dailyStats

    fun loadDailyStats() {
        viewModelScope.launch {
            val sevenDaysAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
            _dailyStats.value = repository.getDailyStats(sevenDaysAgo)
        }
    }

    // ── Event channel ──────────────────────────────────────────────────────────
    private val _campaignEvents = MutableSharedFlow<CampaignEvent>(extraBufferCapacity = 10)
    val campaignEvents: SharedFlow<CampaignEvent> = _campaignEvents

    // ── Contacts for selected group ────────────────────────────────────────────
    fun getContactsForGroup(groupId: Int): Flow<List<ContactEntity>> = repository.getContactsForGroup(groupId)

    // ── Template CRUD ──────────────────────────────────────────────────────────
    fun saveTemplate(name: String, content: String) {
        viewModelScope.launch { repository.insertTemplate(TemplateEntity(name = name, content = content)) }
    }
    fun deleteTemplate(template: TemplateEntity) {
        viewModelScope.launch { repository.deleteTemplateById(template.id) }
    }

    // ── Group CRUD ─────────────────────────────────────────────────────────────
    fun saveGroupWithContacts(groupName: String, contactsText: String) {
        viewModelScope.launch {
            val groupId = repository.insertContactGroup(ContactGroupEntity(name = groupName)).toInt()
            val lines = contactsText.split("\n")
            for (line in lines) {
                if (line.trim().isEmpty()) continue
                val parts = line.split(",")
                val rawPhone = parts[0].trim()
                val name = if (parts.size > 1) parts[1].trim() else "Client"
                val cleanedPhone = formatPhoneNumber(rawPhone, defaultCountryCode.value)
                if (cleanedPhone.isNotEmpty()) {
                    repository.insertContact(ContactEntity(groupId = groupId, name = name, phone = cleanedPhone))
                }
            }
        }
    }

    fun saveGroupFromCsvContacts(groupName: String, contacts: List<CsvImporter.ImportedContact>) {
        viewModelScope.launch {
            val groupId = repository.insertContactGroup(ContactGroupEntity(name = groupName)).toInt()
            for (c in contacts) {
                val cleaned = formatPhoneNumber(c.phone, defaultCountryCode.value)
                if (cleaned.isNotEmpty()) {
                    repository.insertContact(ContactEntity(groupId = groupId, name = c.name, phone = cleaned))
                }
            }
        }
    }

    fun deleteGroup(group: ContactGroupEntity) {
        viewModelScope.launch { repository.deleteContactGroupById(group.id) }
    }

    fun addContactToGroup(groupId: Int, name: String, phone: String) {
        viewModelScope.launch {
            val cleanedPhone = formatPhoneNumber(phone, defaultCountryCode.value)
            if (cleanedPhone.isNotEmpty()) {
                repository.insertContact(ContactEntity(groupId = groupId, name = name, phone = cleanedPhone))
            }
        }
    }

    fun deleteContact(contact: ContactEntity) {
        viewModelScope.launch { repository.deleteContactById(contact.id) }
    }

    // ── History CRUD ──────────────────────────────────────────────────────────
    fun clearLogs() { viewModelScope.launch { repository.clearHistoryLogs() } }

    // ── Media management ──────────────────────────────────────────────────────
    fun setMedia(uris: List<Uri>, mimeType: String, displayName: String) {
        selectedMediaUris.value = uris
        selectedMediaMimeType.value = mimeType
        selectedMediaName.value = displayName
    }

    fun clearMedia() {
        selectedMediaUris.value = emptyList()
        selectedMediaMimeType.value = null
        selectedMediaName.value = null
    }

    // ── Spintax parser ────────────────────────────────────────────────────────
    fun parseSpintax(text: String): String {
        var result = text
        val regex = Regex("\\{\\{([^}]+)\\}\\}")
        var match = regex.find(result)
        while (match != null) {
            val options = match.groupValues[1].split("|")
            result = result.replaceFirst(match.value, options.random())
            match = regex.find(result)
        }
        return result
    }

    // ── Gemini AI rephrasing ──────────────────────────────────────────────────
    /**
     * Calls Gemini 2.0 Flash via Firebase AI SDK to rephrase [message] with the given [tone].
     * Falls back to the original message on any error.
     */
    private suspend fun rephraseWithGemini(message: String, tone: String, contactPhone: String): String {
        return try {
            isGeminiRephrasing.value = true
            val model = Firebase.ai(backend = GenerativeBackend.googleAI())
                .generativeModel("gemini-2.0-flash")
            val prompt = buildString {
                appendLine("Rephrase the following WhatsApp marketing message in a $tone tone.")
                appendLine("Keep ALL template variables like {name}, {phone}, {var1}, {var2}, {var3} exactly as they appear.")
                appendLine("Keep the same factual offer details. Only vary vocabulary, sentence structure, and style.")
                if (autoTranslateEnabled.value) {
                    appendLine("CRITICAL: Detect the region from the phone prefix of '$contactPhone'.")
                    appendLine("Translate the final output into the most common native language spoken in that region.")
                }
                appendLine("Return ONLY the final message with no explanation, quotes, or preamble.")
                appendLine()
                appendLine("Original message:")
                appendLine(message)
            }
            val response = model.generateContent(prompt)
            response.text?.trim() ?: message
        } catch (e: Exception) {
            Log.w("Gemini", "Rephrasing failed, using original: ${e.message}")
            message
        } finally {
            isGeminiRephrasing.value = false
        }
    }

    // ── Campaign execution ─────────────────────────────────────────────────────
    fun startCampaign() {
        if (isCampaignRunning.value && !isCampaignPaused.value) return

        if (isCampaignPaused.value) {
            isCampaignPaused.value = false
            campaignStatusText.value = "Resuming campaign..."
            resumeCampaignLoop()
            return
        }

        viewModelScope.launch {
            val targets = mutableListOf<TargetContact>()
            val group = selectedGroup.value
            if (group != null) {
                val contacts = repository.getContactsForGroupSync(group.id)
                targets.addAll(contacts.map { TargetContact(it.name, it.phone) })
            }

            val manualText = customNumbers.value
            if (manualText.isNotEmpty()) {
                for (line in manualText.split("\n")) {
                    if (line.trim().isEmpty()) continue
                    val parts = line.split(",")
                    val rawPhone = parts[0].trim()
                    val name = if (parts.size > 1) parts[1].trim() else "Client"
                    val v1 = if (parts.size > 2) parts[2].trim() else ""
                    val v2 = if (parts.size > 3) parts[3].trim() else ""
                    val v3 = if (parts.size > 4) parts[4].trim() else ""
                    val cleanedPhone = formatPhoneNumber(rawPhone, defaultCountryCode.value)
                    if (cleanedPhone.isNotEmpty()) targets.add(TargetContact(name, cleanedPhone, v1, v2, v3))
                }
            }

            if (targets.isEmpty()) {
                campaignStatusText.value = "Error: No valid contacts found"
                return@launch
            }

            campaignTargets.value = targets
            currentContactIndex.value = 0
            campaignTotal.value = targets.size
            campaignProgress.value = 0
            campaignSuccessCount.value = 0
            campaignFailureCount.value = 0
            isCampaignRunning.value = true
            isCampaignPaused.value = false
            campaignStatusText.value = "Starting Campaign..."
            resumeCampaignLoop()
        }
    }

    private fun resumeCampaignLoop() {
        campaignJob?.cancel()
        campaignJob = viewModelScope.launch {
            val targets = campaignTargets.value
            val templateText = selectedTemplate.value?.content ?: "Hello {name}!"
            val mediaUris = selectedMediaUris.value
            val mediaMime = selectedMediaMimeType.value

            // Smart rotation — tracks which package to use per message
            var currentRotationPackage = if (whatsAppPackage.value == "AUTO") "com.whatsapp" else whatsAppPackage.value

            while (currentContactIndex.value < targets.size) {
                if (isCampaignPaused.value) {
                    campaignStatusText.value = "Campaign Paused"
                    break
                }

                val index = currentContactIndex.value
                val contact = targets[index]
                val dispatchStart = System.currentTimeMillis()

                if (repository.isBlacklisted(contact.phone)) {
                    campaignStatusText.value = "Skipped ${contact.name} (Blacklisted)"
                    campaignFailureCount.value++
                    repository.insertHistoryLog(
                        HistoryLogEntity(
                            phone = contact.phone,
                            contactName = contact.name,
                            message = "(Skipped)",
                            status = "FAILED (BLACKLISTED)"
                        )
                    )
                    currentContactIndex.value++
                    continue
                }

                campaignProgress.value = index + 1
                currentContactName.value = contact.name
                currentContactPhone.value = contact.phone
                campaignStatusText.value = "Sending to ${contact.name} (${index + 1}/${targets.size})"

                // Smart account rotation logic
                if (smartRotationEnabled.value && whatsAppPackage.value == "AUTO" && rotateAfterCount.value > 0) {
                    currentRotationPackage = if ((index / rotateAfterCount.value) % 2 == 0) "com.whatsapp" else "com.whatsapp.w4b"
                }

                // Build personalized message
                var personalizedMsg = templateText
                    .replace("{name}", contact.name)
                    .replace("{phone}", contact.phone)
                    .replace("{var1}", contact.var1)
                    .replace("{var2}", contact.var2)
                    .replace("{var3}", contact.var3)
                personalizedMsg = parseSpintax(personalizedMsg)

                // Gemini AI rephrasing (Phase 1B)
                if (geminiRephrasingEnabled.value) {
                    campaignStatusText.value = "AI rephrasing for ${contact.name}..."
                    personalizedMsg = rephraseWithGemini(personalizedMsg, geminiTone.value, contact.phone)
                }

                val effectivePkg = if (whatsAppPackage.value == "AUTO" && smartRotationEnabled.value) currentRotationPackage
                                   else whatsAppPackage.value

                // Emit campaign event — with or without media
                if (mediaUris.isNotEmpty() && mediaMime != null) {
                    _campaignEvents.emit(
                        CampaignEvent.LaunchWhatsAppWithMedia(
                            mediaUris = mediaUris,
                            mimeType = mediaMime,
                            contactPhone = contact.phone,
                            message = personalizedMsg,
                            contactIndex = index,
                            contactName = contact.name,
                            packageName = effectivePkg
                        )
                    )
                } else {
                    val encodedMsg = URLEncoder.encode(personalizedMsg, "UTF-8")
                    val uriString = "https://api.whatsapp.com/send?phone=${contact.phone}&text=$encodedMsg"
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        if (effectivePkg != "AUTO") setPackage(effectivePkg)
                    }
                    _campaignEvents.emit(
                        CampaignEvent.LaunchWhatsApp(
                            intent = intent,
                            contactIndex = index,
                            contactName = contact.name,
                            contactPhone = contact.phone,
                            message = personalizedMsg
                        )
                    )
                }

                // Wait for result — AUTO mode races sent vs failed vs timeout
                val mode = sendMode.value
                val durationSecs: Int
                if (mode == "AUTO" && WhatsAppAutomationService.isServiceConnected.value) {
                    try {
                        val result = withTimeout(8000L) {
                            // Race: whichever flow emits first wins
                            select<String> {
                                WhatsAppAutomationService.messageSentFlow.onReceive { "SENT" }
                                WhatsAppAutomationService.messageFailedFlow.onReceive { it }
                            }
                        }
                        durationSecs = ((System.currentTimeMillis() - dispatchStart) / 1000).toInt()
                        if (result.startsWith("SENT")) {
                            campaignSuccessCount.value += 1
                            repository.insertHistoryLog(HistoryLogEntity(
                                phone = contact.phone, contactName = contact.name,
                                message = personalizedMsg, status = "SENT (AUTO)",
                                mediaUri = if (mediaUris.isNotEmpty()) "Multiple Files" else null, durationSeconds = durationSecs
                            ))
                        } else {
                            campaignFailureCount.value += 1
                            repository.insertHistoryLog(HistoryLogEntity(
                                phone = contact.phone, contactName = contact.name,
                                message = personalizedMsg, status = result,
                                mediaUri = mediaUri?.toString(), durationSeconds = durationSecs
                            ))
                        }
                    } catch (e: Exception) {
                        durationSecs = ((System.currentTimeMillis() - dispatchStart) / 1000).toInt()
                        Log.e("Campaign", "Timeout waiting for send/fail event", e)
                        campaignFailureCount.value += 1
                        repository.insertHistoryLog(HistoryLogEntity(
                            phone = contact.phone, contactName = contact.name,
                            message = personalizedMsg, status = "FAILED (TIMEOUT)",
                            mediaUri = mediaUri?.toString(), durationSeconds = durationSecs
                        ))
                    }
                } else {
                    // Semi-auto — just log optimistically
                    durationSecs = 0
                    campaignSuccessCount.value += 1
                    repository.insertHistoryLog(HistoryLogEntity(
                        phone = contact.phone, contactName = contact.name,
                        message = personalizedMsg, status = "SENT (SEMI-AUTO)",
                        mediaUri = mediaUri?.toString(), durationSeconds = durationSecs
                    ))
                }

                currentContactIndex.value = index + 1

                // Inter-message delay (with anti-ban auto-pause)
                if (currentContactIndex.value < targets.size) {
                    val processedCount = currentContactIndex.value
                    if (autoPauseEnabled.value && processedCount > 0 && processedCount % autoPauseAfterCount.value == 0) {
                        val pauseSecs = autoPauseDurationSeconds.value.coerceAtLeast(5)
                        for (sec in pauseSecs downTo 1) {
                            if (isCampaignPaused.value) break
                            campaignStatusText.value = "Anti-Ban Pause: ${sec}s remaining (cooling down)..."
                            delay(1000L)
                        }
                    } else {
                        val delayMs = if (useRandomDelay.value) {
                            val min = minDelaySeconds.value.coerceAtLeast(1)
                            val max = maxDelaySeconds.value.coerceAtLeast(min)
                            (min..max).random() * 1000L
                        } else {
                            messageInterval.value * 1000L
                        }
                        val secondsToWait = (delayMs / 1000).toInt()
                        for (sec in secondsToWait downTo 1) {
                            if (isCampaignPaused.value) break
                            campaignStatusText.value = "Next contact in ${sec}s..."
                            delay(1000L)
                        }
                    }
                }
            }

            if (currentContactIndex.value >= targets.size) {
                _campaignEvents.emit(CampaignEvent.CampaignFinished)
                campaignStatusText.value = "Campaign Finished! ✓ ${campaignSuccessCount.value} sent, ✗ ${campaignFailureCount.value} failed"
                isCampaignRunning.value = false
                isCampaignPaused.value = false
                loadDailyStats() // refresh analytics
            }
        }
    }

    fun pauseCampaign() {
        if (isCampaignRunning.value && !isCampaignPaused.value) {
            isCampaignPaused.value = true
            campaignStatusText.value = "Campaign Paused"
        }
    }

    fun stopCampaign() {
        campaignJob?.cancel()
        campaignJob = null
        isCampaignRunning.value = false
        isCampaignPaused.value = false
        campaignStatusText.value = "Campaign Stopped"
    }

    private fun formatPhoneNumber(phone: String, defaultCode: String): String {
        val digits = phone.replace(Regex("[^0-9]"), "")
        if (digits.isEmpty()) return ""
        return if (phone.startsWith("+")) phone.replace(Regex("[^0-9+]"), "")
        else "${defaultCode.replace(Regex("[^0-9+]"), "")}$digits"
    }

    fun generateWhatsAppIntents(contacts: List<TargetContact>, templateMessage: String): List<Intent> {
        return contacts.map { contact ->
            var personalizedMsg = templateMessage
                .replace("{name}", contact.name)
                .replace("{phone}", contact.phone)
                .replace("{var1}", contact.var1)
                .replace("{var2}", contact.var2)
                .replace("{var3}", contact.var3)
            personalizedMsg = parseSpintax(personalizedMsg)
            val encodedMsg = try { URLEncoder.encode(personalizedMsg, "UTF-8") } catch (e: Exception) { personalizedMsg }
            val uriString = "https://api.whatsapp.com/send?phone=${contact.phone}&text=$encodedMsg"
            Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                val pkg = whatsAppPackage.value
                if (pkg != "AUTO") setPackage(pkg)
            }
        }
    }

    // ── WA Chats scraping ──────────────────────────────────────────────────────
    val scrapedChats = WhatsAppAutomationService.scrapedChats

    fun toggleScrapedChatSelected(chatName: String) {
        val list = WhatsAppAutomationService.scrapedChats.value.toMutableList()
        val idx = list.indexOfFirst { it.name == chatName }
        if (idx != -1) { list[idx] = list[idx].copy(isSelected = !list[idx].isSelected) }
        WhatsAppAutomationService.scrapedChats.value = list
    }

    fun setAllScrapedChatsSelected(selected: Boolean, filterPredicate: ((ScrapedChat) -> Boolean)? = null) {
        WhatsAppAutomationService.scrapedChats.value = WhatsAppAutomationService.scrapedChats.value.map { chat ->
            if (filterPredicate == null || filterPredicate(chat)) chat.copy(isSelected = selected) else chat
        }
    }

    fun saveScrapedChatsToGroup(groupName: String, scrapedList: List<ScrapedChat>, deviceContacts: List<DeviceContact>) {
        viewModelScope.launch {
            val groupId = repository.insertContactGroup(ContactGroupEntity(name = groupName)).toInt()
            for (chat in scrapedList) {
                var targetPhone = ""
                val digitsOnly = chat.name.replace(Regex("[^0-9]"), "")
                if (chat.name.startsWith("+") || (digitsOnly.length >= 8 && chat.name == digitsOnly)) {
                    targetPhone = chat.name
                } else {
                    deviceContacts.find { it.name.equals(chat.name, ignoreCase = true) }?.let { targetPhone = it.phone }
                }
                val cleanedPhone = if (targetPhone.isNotEmpty()) formatPhoneNumber(targetPhone, defaultCountryCode.value) else ""
                repository.insertContact(ContactEntity(groupId = groupId, name = chat.name, phone = cleanedPhone.ifEmpty { "0" }))
            }
        }
    }
}

// ── Data models ────────────────────────────────────────────────────────────────
data class TargetContact(
    val name: String,
    val phone: String,
    val var1: String = "",
    val var2: String = "",
    val var3: String = ""
)

sealed class CampaignEvent {
    data class LaunchWhatsApp(
        val intent: Intent,
        val contactIndex: Int,
        val contactName: String,
        val contactPhone: String,
        val message: String
    ) : CampaignEvent()

    /** Fired when a campaign contact has an attached media file */
    data class LaunchWhatsAppWithMedia(
        val mediaUris: List<Uri>,
        val mimeType: String,
        val contactPhone: String,
        val message: String,
        val contactIndex: Int,
        val contactName: String,
        val packageName: String
    ) : CampaignEvent()

    object CampaignFinished : CampaignEvent()
}

class AppViewModelFactory(
    private val application: Application,
    private val repository: AppRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AppViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return AppViewModel(application, repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
