package com.example

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

class WhatsAppAutomationService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val packageName = event.packageName?.toString() ?: return
        if (packageName != "com.whatsapp" && packageName != "com.whatsapp.w4b") {
            return
        }

        val rootNode = rootInActiveWindow ?: return

        // 1. Scrape chats from the current WhatsApp screen dynamically
        try {
            val detected = scanChatList(rootNode)
            if (detected.isNotEmpty()) {
                val current = scrapedChats.value.toMutableList()
                var updated = false
                for (newChat in detected) {
                    val idx = current.indexOfFirst { it.name == newChat.name }
                    if (idx != -1) {
                        val existing = current[idx]
                        val merged = newChat.copy(isSelected = existing.isSelected)
                        if (merged != existing) {
                            current[idx] = merged
                            updated = true
                        }
                    } else {
                        current.add(newChat)
                        updated = true
                    }
                }
                if (updated) {
                    scrapedChats.value = current
                    Log.d("WhatsAppAutomation", "Scraped ${detected.size} chats. Total unique: ${current.size}")
                }
            }
        } catch (e: Exception) {
            Log.e("WhatsAppAutomation", "Error scraping chats: ${e.message}")
        }

        // 2. Auto-dismiss "Not on WhatsApp" / invalid number dialogs BEFORE trying to click Send
        if (tryDismissInvalidNumberDialog(rootNode)) {
            Log.w("WhatsAppAutomation", "Dismissed invalid-number dialog — emitting FAILED")
            messageFailedFlow.tryEmit("FAILED (INVALID NUMBER)")
            performGlobalAction(GLOBAL_ACTION_BACK)
            return // Don't attempt to click Send
        }

        // 3. Auto-click Send buttons
        val sendButtonIds = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp:id/send_button",
            "com.whatsapp.w4b:id/send",
            "com.whatsapp.w4b:id/send_button"
        )

        var clicked = false

        for (id in sendButtonIds) {
            val nodes = rootNode.findAccessibilityNodeInfosByViewId(id)
            if (!nodes.isNullOrEmpty()) {
                val button = nodes[0]
                if (button.isEnabled) {
                    button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    clicked = true
                    Log.d("WhatsAppAutomation", "Clicked send button via ID: $id")
                    break
                }
            }
        }

        // Fallback: search by text "Send"
        if (!clicked) {
            val sendNodes = rootNode.findAccessibilityNodeInfosByText("Send")
            if (!sendNodes.isNullOrEmpty()) {
                for (node in sendNodes) {
                    if (node.isClickable || node.parent?.isClickable == true) {
                        val targetNode = if (node.isClickable) node else node.parent
                        targetNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        clicked = true
                        Log.d("WhatsAppAutomation", "Clicked send button via text: Send")
                        break
                    }
                }
            }
        }

        if (clicked) {
            messageSentFlow.tryEmit(true)
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    /**
     * Detects and dismisses dialogs indicating the contact is not on WhatsApp.
     * Tries three strategies in order:
     *   A) Standard Android dialog button IDs (android:id/button1)
     *   B) WhatsApp-specific button IDs
     *   C) Text-based fallback (clickable nodes matching "ok", "close", etc.)
     * @return true if a dialog was found and dismissed
     */
    private fun tryDismissInvalidNumberDialog(rootNode: AccessibilityNodeInfo): Boolean {
        val errorPhrases = listOf(
            "not on whatsapp",
            "phone number shared via url is invalid",
            "invalid phone number",
            "this phone number does not exist",
            "no account found",
            "number not registered",
            "couldn't find this account"
        )

        val allTexts = mutableListOf<String>()
        collectAllTexts(rootNode, allTexts)

        val hasErrorText = allTexts.any { text ->
            errorPhrases.any { phrase -> text.lowercase().contains(phrase) }
        }

        if (!hasErrorText) return false

        // Strategy A: Standard Android AlertDialog buttons
        val systemButtonIds = listOf("android:id/button1", "android:id/button2", "android:id/button3")
        for (btnId in systemButtonIds) {
            val nodes = rootNode.findAccessibilityNodeInfosByViewId(btnId)
            if (!nodes.isNullOrEmpty() && nodes[0].isEnabled) {
                nodes[0].performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Log.d("WhatsAppAutomation", "Dialog dismissed via system ID: $btnId")
                return true
            }
        }

        // Strategy B: WhatsApp-specific dismiss button IDs
        val waButtonIds = listOf(
            "com.whatsapp:id/ok_btn",
            "com.whatsapp:id/dismiss_btn",
            "com.whatsapp:id/positive_btn",
            "com.whatsapp.w4b:id/ok_btn",
            "com.whatsapp.w4b:id/dismiss_btn",
            "com.whatsapp.w4b:id/positive_btn"
        )
        for (btnId in waButtonIds) {
            val nodes = rootNode.findAccessibilityNodeInfosByViewId(btnId)
            if (!nodes.isNullOrEmpty() && nodes[0].isEnabled) {
                nodes[0].performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Log.d("WhatsAppAutomation", "Dialog dismissed via WA ID: $btnId")
                return true
            }
        }

        // Strategy C: Text-based — find clickable node matching dismiss keywords
        val dismissKeywords = listOf("ok", "okay", "close", "dismiss", "continue", "got it", "cancel")
        val clickableNodes = mutableListOf<AccessibilityNodeInfo>()
        collectClickableNodes(rootNode, clickableNodes)
        for (node in clickableNodes) {
            val text = (node.text?.toString() ?: node.contentDescription?.toString() ?: "").lowercase().trim()
            if (dismissKeywords.any { text == it || text.contains(it) }) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Log.d("WhatsAppAutomation", "Dialog dismissed via text: '$text'")
                return true
            }
        }

        return false
    }

    private fun collectAllTexts(node: AccessibilityNodeInfo?, result: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it) }
        for (i in 0 until node.childCount) collectAllTexts(node.getChild(i), result)
    }

    private fun collectClickableNodes(node: AccessibilityNodeInfo?, result: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        if (node.isClickable && node.isEnabled) result.add(node)
        for (i in 0 until node.childCount) collectClickableNodes(node.getChild(i), result)
    }

    // ── Chat scraping (unchanged logic) ──────────────────────────────────────

    private fun scanChatList(rootNode: AccessibilityNodeInfo): List<ScrapedChat> {
        val chatsMap = mutableMapOf<String, ScrapedChat>()
        val idList = mutableListOf<ScrapedChat>()
        traverseNodesForChats(rootNode, idList)
        for (chat in idList) chatsMap[chat.name] = chat

        try {
            val bypassList = extractChatsByBypass(rootNode)
            for (chat in bypassList) {
                val existing = chatsMap[chat.name]
                if (existing == null) {
                    chatsMap[chat.name] = chat
                } else {
                    chatsMap[chat.name] = existing.copy(
                        lastMessage = if (existing.lastMessage.isEmpty()) chat.lastMessage else existing.lastMessage,
                        isUnread = existing.isUnread || chat.isUnread,
                        isSentByMe = existing.isSentByMe || chat.isSentByMe,
                        isReadByThem = existing.isReadByThem || chat.isReadByThem
                    )
                }
            }
        } catch (e: Exception) {
            Log.e("WhatsAppAutomation", "Error in bypass scanning: ${e.message}")
        }

        return chatsMap.values.toList()
    }

    private fun extractChatsByBypass(rootNode: AccessibilityNodeInfo): List<ScrapedChat> {
        val chats = mutableListOf<ScrapedChat>()
        val visitedClickable = mutableSetOf<AccessibilityNodeInfo>()
        findClickableRows(rootNode, visitedClickable)

        for (row in visitedClickable) {
            val textViews = mutableListOf<AccessibilityNodeInfo>()
            getTextViewDescendants(row, textViews)
            if (textViews.isEmpty()) continue

            val texts = textViews.map { it.text?.toString() ?: "" }.filter { it.isNotBlank() }
            if (texts.isEmpty()) continue

            val firstText = texts[0].trim()
            val systemKeywords = listOf("Chats", "Updates", "Calls", "Communities", "Search", "Settings", "New Group", "New broadcast", "Linked devices", "Starred messages", "Meta AI")
            if (systemKeywords.any { firstText.equals(it, ignoreCase = true) || firstText.contains("Search...", ignoreCase = true) }) continue
            if (firstText.length > 50) continue

            var lastMessage = ""
            var isUnread = false
            var isSentByMe = false
            var isReadByThem = false

            if (texts.size > 1) {
                val second = texts[1]
                val isTime = second.contains(":") || second.contains("AM") || second.contains("PM") ||
                             second.equals("Yesterday", ignoreCase = true) || second.equals("Today", ignoreCase = true) ||
                             second.matches(Regex("\\d{1,2}/\\d{1,2}/\\d{2,4}"))
                lastMessage = if (isTime && texts.size > 2) texts[2] else second
            }

            inspectDescendantsForStatus(row) { unread, sent, read ->
                if (unread) isUnread = true
                if (sent) isSentByMe = true
                if (read) isReadByThem = true
            }

            for (tv in textViews) {
                val txt = tv.text?.toString() ?: ""
                val id = tv.viewIdResourceName ?: ""
                if (id.contains("unseen") || id.contains("unread") || (txt.length in 1..3 && txt.all { it.isDigit() } && tv != textViews[0])) {
                    isUnread = true
                }
            }

            chats.add(ScrapedChat(name = firstText, lastMessage = lastMessage, isUnread = isUnread, isSentByMe = isSentByMe, isReadByThem = isReadByThem))
        }
        return chats
    }

    private fun findClickableRows(node: AccessibilityNodeInfo?, result: MutableSet<AccessibilityNodeInfo>) {
        if (node == null) return
        if (node.isClickable && (node.className?.contains("ViewGroup") == true ||
                node.className?.contains("RelativeLayout") == true ||
                node.className?.contains("LinearLayout") == true ||
                node.className?.contains("FrameLayout") == true)) {
            val tvs = mutableListOf<AccessibilityNodeInfo>()
            getTextViewDescendants(node, tvs)
            if (tvs.isNotEmpty()) { result.add(node); return }
        }
        for (i in 0 until node.childCount) findClickableRows(node.getChild(i), result)
    }

    private fun getTextViewDescendants(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        if (node.className == "android.widget.TextView") list.add(node)
        for (i in 0 until node.childCount) getTextViewDescendants(node.getChild(i), list)
    }

    private fun inspectDescendantsForStatus(node: AccessibilityNodeInfo, callback: (Boolean, Boolean, Boolean) -> Unit) {
        var unread = false; var sent = false; var read = false
        fun traverse(n: AccessibilityNodeInfo?) {
            if (n == null) return
            val desc = n.contentDescription?.toString() ?: ""
            val id = n.viewIdResourceName ?: ""
            if (desc.contains("unread", ignoreCase = true) || id.contains("unseen") || id.contains("unread")) unread = true
            if (desc.contains("Read", ignoreCase = true) || desc.contains("Seen", ignoreCase = true) || desc.contains("blue", ignoreCase = true) || desc.contains("double tick", ignoreCase = true)) { sent = true; read = true }
            else if (desc.contains("Sent", ignoreCase = true) || desc.contains("Delivered", ignoreCase = true) || desc.contains("single tick", ignoreCase = true)) sent = true
            for (i in 0 until n.childCount) traverse(n.getChild(i))
        }
        traverse(node); callback(unread, sent, read)
    }

    private fun traverseNodesForChats(node: AccessibilityNodeInfo?, chats: MutableList<ScrapedChat>) {
        if (node == null) return
        val id = node.viewIdResourceName ?: ""
        if (id.endsWith("conversations_row_contact_name") || id.endsWith("chat_name") || id.endsWith("contact_name")) {
            val parent = node.parent
            if (parent != null) {
                val name = node.text?.toString() ?: ""
                if (name.isNotBlank()) {
                    var lastMessage = ""; var isUnread = false; var isSentByMe = false; var isReadByThem = false
                    listOf("com.whatsapp:id/conversations_row_unseen_count", "com.whatsapp.w4b:id/conversations_row_unseen_count",
                           "com.whatsapp:id/unseen_notification_indicator", "com.whatsapp.w4b:id/unseen_notification_indicator")
                        .forEach { uid -> if (!parent.findAccessibilityNodeInfosByViewId(uid).isNullOrEmpty()) { isUnread = true; return@forEach } }
                    listOf("com.whatsapp:id/conversations_row_message", "com.whatsapp.w4b:id/conversations_row_message",
                           "com.whatsapp:id/last_message", "com.whatsapp.w4b:id/last_message")
                        .forEach { mid -> parent.findAccessibilityNodeInfosByViewId(mid)?.firstOrNull()?.let { lastMessage = it.text?.toString() ?: ""; return@forEach } }
                    listOf("com.whatsapp:id/conversations_row_status_view", "com.whatsapp.w4b:id/conversations_row_status_view",
                           "com.whatsapp:id/msg_status", "com.whatsapp.w4b:id/msg_status")
                        .forEach { sid ->
                            parent.findAccessibilityNodeInfosByViewId(sid)?.firstOrNull()?.let {
                                isSentByMe = true
                                val desc = it.contentDescription?.toString() ?: ""
                                if (desc.contains("Read", ignoreCase = true) || desc.contains("Seen", ignoreCase = true) || desc.contains("blue", ignoreCase = true)) isReadByThem = true
                                return@forEach
                            }
                        }
                    chats.add(ScrapedChat(name = name, lastMessage = lastMessage, isUnread = isUnread, isSentByMe = isSentByMe, isReadByThem = isReadByThem))
                }
            }
        }
        for (i in 0 until node.childCount) traverseNodesForChats(node.getChild(i), chats)
    }

    override fun onInterrupt() { Log.d("WhatsAppAutomation", "Service Interrupted") }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d("WhatsAppAutomation", "Service Connected")
        isServiceConnected.value = true
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isServiceConnected.value = false
        return super.onUnbind(intent)
    }

    companion object {
        val isServiceConnected = MutableStateFlow(false)
        /** Emitted when auto-click send succeeds */
        val messageSentFlow = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
        /** Emitted when an invalid-number dialog was detected and dismissed */
        val messageFailedFlow = MutableSharedFlow<String>(extraBufferCapacity = 1)
        val scrapedChats = MutableStateFlow<List<ScrapedChat>>(emptyList())
    }
}

data class ScrapedChat(
    val name: String,
    val lastMessage: String,
    val isUnread: Boolean,
    val isSentByMe: Boolean,
    val isReadByThem: Boolean,
    val isSelected: Boolean = false
)
