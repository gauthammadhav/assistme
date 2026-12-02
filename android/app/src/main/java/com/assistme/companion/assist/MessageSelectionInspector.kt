package com.assistme.companion.assist

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Context-Aware Message Intelligence (PoC):
 * Detects SMS long-press in Google Messages via both TYPE_VIEW_LONG_CLICKED
 * and Google Messages' Compose "Actions menu for message" overlay / selection UI,
 * strictly gated on AssistantState.assistantEnabled.
 */
object MessageSelectionInspector {

    private const val TAG = "MessagePoC"
    const val GOOGLE_MESSAGES_PACKAGE = "com.google.android.apps.messaging"

    private const val MAX_ANCESTOR_HOPS = 6
    private const val MAX_SUBTREE_DEPTH = 6
    private const val MAX_SUBTREE_NODES = 48
    private const val SELECTION_SCAN_THROTTLE_MS = 180L
    private const val DUPLICATE_DISPATCH_DEBOUNCE_MS = 1800L
    private const val MAX_FIND_DEPTH = 20
    private const val MAX_FIND_NODES = 800
    private const val MAX_SELECTED_SEARCH_NODES = 600

    data class ExtractedSmsEvent(
        val text: String,
        val trigger: String,
        val matchClass: String,
        val matchViewId: String
    )

    var onMessageExtracted: ((ExtractedSmsEvent) -> Unit)? = null

    private var lastSelectionScanMs = 0L
    private var lastLoggedSelectionKey = ""
    private var lastActionsMenuKey = ""
    private var lastLongClickEventTimeMs = 0L
    private var lastDispatchedNormalizedText = ""
    private var lastDispatchedElapsedMs = 0L

    private val EXCLUDED_REGION_IDS = listOf(
        "toolbar",
        "action_bar",
        "top_app_bar",
        "app_bar",
        "header",
        "conversation_title",
        "contact_name",
        "recipient",
        "compose",
        "send_button",
        "send_message",
        "bottom_bar",
        "navigation",
        "search",
        "fab",
        "chip",
        "suggestion",
        "smart_reply",
        "conversation_list",
        "conversation_name",
        "conversation_snippet",
        "contact_picker",
        "avatar"
    )

    private val NON_BODY_NODE_IDS = listOf(
        "timestamp",
        "date",
        "status",
        "sim_label",
        "sender",
        "contact",
        "name",
        "title",
        "subtitle",
        "avatar",
        "reaction",
        "badge",
        "delivered",
        "read_receipt"
    )

    private val TIME_ONLY_REGEX = Regex("^\\d{1,2}:\\d{2}(\\s?[APap][Mm])?$")
    private val SELECTION_COUNT_REGEX = Regex("^\\d+(\\s+selected)?$", RegexOption.IGNORE_CASE)
    private val ACTION_MENU_LABELS = setOf(
        "actions menu for message",
        "copy",
        "copy text",
        "delete",
        "star",
        "unstar",
        "forward",
        "reply",
        "share",
        "pin",
        "unpin",
        "view details",
        "info",
        "more",
        "more options",
        "select",
        "select more",
        "react",
        "add reaction",
        "dismiss",
        "close"
    )
    private val METADATA_LABELS = setOf(
        "sms",
        "mms",
        "rcs",
        "delivered",
        "read",
        "sent",
        "sending",
        "sending...",
        "now",
        "today",
        "yesterday",
        "tap to retry",
        "not sent"
    )

    private data class CandidateText(
        val value: String,
        val fromViewId: String,
        val fromClass: String,
        val sourceKind: String
    )

    fun resetSession() {
        lastLoggedSelectionKey = ""
        lastActionsMenuKey = ""
        lastSelectionScanMs = 0L
        lastLongClickEventTimeMs = 0L
        lastDispatchedNormalizedText = ""
        lastDispatchedElapsedMs = 0L
    }

    fun handleLongClick(
        event: AccessibilityEvent,
        activeWindowRoot: AccessibilityNodeInfo?,
        screenHeightPx: Int
    ) {
        val pkg = event.packageName?.toString()
        if (pkg != GOOGLE_MESSAGES_PACKAGE) return

        if (event.eventTime > 0L && event.eventTime == lastLongClickEventTimeMs) {
            return
        }
        lastLongClickEventTimeMs = event.eventTime

        val source = event.source
        if (source == null) {
            val focused = activeWindowRoot?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            Log.w(
                TAG,
                "DIAGNOSTIC: TYPE_VIEW_LONG_CLICKED in $pkg had null event.source; " +
                    "focused=${focused?.className}(id=${focused?.viewIdResourceName})."
            )
            return
        }

        inspectSingleTargetNode(
            trigger = "TYPE_VIEW_LONG_CLICKED",
            source = source,
            screenHeightPx = screenHeightPx
        )
    }

    fun handleWindowOrContentChanged(
        event: AccessibilityEvent,
        activeWindowRoot: AccessibilityNodeInfo?,
        windows: List<AccessibilityWindowInfo>,
        screenHeightPx: Int
    ) {
        val eventPkg = event.packageName?.toString()
        val messagingWindows = windows.filter { it.root?.packageName?.toString() == GOOGLE_MESSAGES_PACKAGE }
        val activeIsMessaging = activeWindowRoot?.packageName?.toString() == GOOGLE_MESSAGES_PACKAGE
        if (eventPkg != GOOGLE_MESSAGES_PACKAGE && messagingWindows.isEmpty() && !activeIsMessaging) {
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastSelectionScanMs < SELECTION_SCAN_THROTTLE_MS) return
        lastSelectionScanMs = now

        val root = resolveMessagingRoot(activeWindowRoot, windows) ?: return

        // 1. Check for Google Messages Compose "Actions menu for message" overlay opened on long-press
        val actionsMenu = findNodeByContentDesc(root, "Actions menu for message")
        if (actionsMenu != null) {
            inspectActionsMenuOverlay(actionsMenu, root, screenHeightPx)
            return
        } else {
            lastActionsMenuKey = ""
        }

        // 2. Fallback: check explicit selected/checked flags inside message_list
        val messageList = findNodeByIdSuffix(root, "message_list", skipMessageListChildren = false)
        if (messageList != null) {
            val selectedNode = findSelectedMessageNode(messageList)
            if (selectedNode != null) {
                val itemRect = Rect().also { selectedNode.getBoundsInScreen(it) }
                val selectionKey = "${selectedNode.viewIdResourceName}:$itemRect"
                if (selectionKey == lastLoggedSelectionKey) return
                lastLoggedSelectionKey = selectionKey

                inspectSingleTargetNode(
                    trigger = "SELECTION_FLAG",
                    source = selectedNode,
                    screenHeightPx = screenHeightPx
                )
                return
            }
        }
        lastLoggedSelectionKey = ""
    }

    private fun inspectActionsMenuOverlay(
        actionsMenu: AccessibilityNodeInfo,
        root: AccessibilityNodeInfo,
        screenHeightPx: Int
    ) {
        val overlayRoot = actionsMenu.parent?.parent ?: actionsMenu.parent ?: actionsMenu
        val menuRect = Rect().also { actionsMenu.getBoundsInScreen(it) }
        val overlayRect = Rect().also { overlayRoot.getBoundsInScreen(it) }
        val key = "$menuRect:${overlayRoot.childCount}"
        if (key == lastActionsMenuKey) return
        lastActionsMenuKey = key

        val dump = ArrayList<String>()
        val candidates = ArrayList<CandidateText>()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(overlayRoot to 0)
        var visited = 0

        while (stack.isNotEmpty() && visited < 140) {
            val (node, depth) = stack.removeLast()
            visited++
            val cls = node.className?.toString()?.substringAfterLast('.') ?: "?"
            val id = node.viewIdResourceName?.substringAfterLast('/') ?: "-"
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val r = Rect().also { node.getBoundsInScreen(it) }

            if (txt.isNotEmpty() || desc.isNotEmpty() || id != "-" || depth <= 2) {
                dump.add("d$depth:$cls#$id(t=${previewForLog(txt)},d=${desc.take(35)},b=$r)")
            }

            if (isValidSmsText(txt, node.viewIdResourceName.orEmpty()) &&
                txt.lowercase() !in ACTION_MENU_LABELS &&
                !SELECTION_COUNT_REGEX.matches(txt)
            ) {
                candidates.add(
                    CandidateText(
                        value = txt,
                        fromViewId = node.viewIdResourceName.orEmpty(),
                        fromClass = node.className?.toString().orEmpty(),
                        sourceKind = "actionsOverlay.text"
                    )
                )
            }
            if (depth < 12) {
                for (i in node.childCount - 1 downTo 0) {
                    node.getChild(i)?.let { stack.addLast(it to depth + 1) }
                }
            }
        }

        val bubblesInRoot = findAllByIdSuffix(root, "message_bubble_context", maxResults = 12)
        Log.i(
            TAG,
            "ACTIONS_MENU_DETECTED | menuRect=$menuRect | overlayRect=$overlayRect | " +
                "bubblesVisibleInRoot=${bubblesInRoot.size} | visited=$visited | nodes=${dump.joinToString(" ; ")}"
        )

        val preferred = candidates.firstOrNull {
            val id = it.fromViewId.lowercase()
            id.contains("message_text") || id.contains("message_body")
        } ?: candidates.maxByOrNull { it.value.length }

        if (preferred != null) {
            Log.i(
                TAG,
                "EXTRACTED_SMS | via=${preferred.sourceKind} | matchClass=${preferred.fromClass} | " +
                    "matchId=${preferred.fromViewId} | text=\"${preferred.value}\""
            )
            dispatchExtractedSms(
                trigger = "ACTIONS_MENU",
                candidate = preferred
            )
        } else {
            Log.w(
                TAG,
                "DIAGNOSTIC: Google Messages opened Actions menu overlay (menuRect=$menuRect, screenH=$screenHeightPx), " +
                    "but neither the overlay nor the obscured background exposed SMS body text in AccessibilityNodeInfo."
            )
        }
    }

    private fun resolveMessagingRoot(
        activeWindowRoot: AccessibilityNodeInfo?,
        windows: List<AccessibilityWindowInfo>
    ): AccessibilityNodeInfo? {
        if (activeWindowRoot?.packageName?.toString() == GOOGLE_MESSAGES_PACKAGE) {
            return activeWindowRoot
        }
        for (win in windows) {
            val root = win.root ?: continue
            if (root.packageName?.toString() == GOOGLE_MESSAGES_PACKAGE) {
                return root
            }
        }
        return null
    }

    private fun inspectSingleTargetNode(
        trigger: String,
        source: AccessibilityNodeInfo,
        screenHeightPx: Int
    ) {
        val sourceClass = source.className?.toString().orEmpty()
        val sourceViewId = source.viewIdResourceName.orEmpty()
        val sourceText = source.text?.toString()?.trim().orEmpty()
        val sourceDesc = source.contentDescription?.toString()?.trim().orEmpty()
        val sourceStateDesc = source.stateDescription?.toString()?.trim().orEmpty()
        val sourceParent = source.parent
        val parentInfo = if (sourceParent != null) {
            "${sourceParent.className}(id=${sourceParent.viewIdResourceName.orEmpty()})"
        } else {
            "none"
        }

        val ancestors = collectAncestors(source)
        val rejectionReason = checkNonMessageRegion(source, ancestors, screenHeightPx)
        if (rejectionReason != null) {
            Log.i(
                TAG,
                "IGNORED non-message element ($trigger): reason=$rejectionReason | " +
                    "class=$sourceClass | viewId=$sourceViewId | parent=$parentInfo"
            )
            return
        }

        val listBoundaryIndex = ancestors.indexOfFirst { isScrollableContainer(it) }
        val itemContainer = when {
            listBoundaryIndex > 0 -> ancestors[listBoundaryIndex - 1]
            listBoundaryIndex == 0 -> source
            else -> findBoundedContainer(source, ancestors, screenHeightPx)
        }

        val itemRect = Rect().also { itemContainer.getBoundsInScreen(it) }
        if (screenHeightPx > 0 && itemRect.height() > (screenHeightPx * 0.78f)) {
            Log.w(
                TAG,
                "IGNORED oversized container ($trigger, h=${itemRect.height()}/$screenHeightPx) | " +
                    "class=$sourceClass | viewId=$sourceViewId | parent=$parentInfo"
            )
            return
        }

        val extracted = extractMessageCandidate(
            source = source,
            itemContainer = itemContainer,
            includeContainerSubtree = listBoundaryIndex >= 0 || itemContainer === source
        )

        Log.i(
            TAG,
            "SELECTED_NODE_INSPECT | trigger=$trigger | class=$sourceClass | viewId=$sourceViewId | " +
                "parent=$parentInfo | sel=${source.isSelected} | stateDesc=${previewForLog(sourceStateDesc)} | " +
                "nodeText=${previewForLog(sourceText)} | contentDesc=${previewForLog(sourceDesc)}"
        )

        if (extracted != null) {
            Log.i(
                TAG,
                "EXTRACTED_SMS | via=${extracted.sourceKind} | matchClass=${extracted.fromClass} | " +
                    "matchId=${extracted.fromViewId} | text=\"${extracted.value}\""
            )
            dispatchExtractedSms(
                trigger = trigger,
                candidate = extracted
            )
        } else {
            Log.w(
                TAG,
                "EXTRACTION_UNAVAILABLE | Selected Google Messages node did not expose verifiable SMS body text " +
                    "(class=$sourceClass, viewId=$sourceViewId, parent=$parentInfo)"
            )
        }
    }

    private fun findNodeByContentDesc(
        root: AccessibilityNodeInfo,
        targetDesc: String
    ): AccessibilityNodeInfo? {
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_FIND_NODES) {
            val (node, depth) = stack.removeLast()
            visited++
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (desc.equals(targetDesc, ignoreCase = true)) {
                return node
            }
            if (depth < MAX_FIND_DEPTH) {
                for (i in node.childCount - 1 downTo 0) {
                    node.getChild(i)?.let { stack.addLast(it to depth + 1) }
                }
            }
        }
        return null
    }

    private fun findAllByIdSuffix(
        root: AccessibilityNodeInfo,
        suffix: String,
        maxResults: Int
    ): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_FIND_NODES && out.size < maxResults) {
            val (node, depth) = stack.removeLast()
            visited++
            val id = node.viewIdResourceName.orEmpty()
            if (id == suffix || id.endsWith(":id/$suffix") || id.endsWith("/$suffix")) {
                out.add(node)
                continue
            }
            if (depth < MAX_FIND_DEPTH) {
                for (i in node.childCount - 1 downTo 0) {
                    node.getChild(i)?.let { stack.addLast(it to depth + 1) }
                }
            }
        }
        return out
    }

    private fun findNodeByIdSuffix(
        root: AccessibilityNodeInfo,
        suffix: String,
        skipMessageListChildren: Boolean
    ): AccessibilityNodeInfo? {
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_FIND_NODES) {
            val (node, depth) = stack.removeLast()
            visited++
            val id = node.viewIdResourceName.orEmpty()
            if (id == suffix || id.endsWith(":id/$suffix") || id.endsWith("/$suffix")) {
                return node
            }
            if (skipMessageListChildren && (id == "message_list" || id.endsWith("/message_list"))) {
                continue
            }
            if (depth < MAX_FIND_DEPTH) {
                for (i in node.childCount - 1 downTo 0) {
                    node.getChild(i)?.let { stack.addLast(it to depth + 1) }
                }
            }
        }
        return null
    }

    private fun findSelectedMessageNode(messageList: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        for (i in 0 until messageList.childCount) {
            messageList.getChild(i)?.let { stack.addLast(it) }
        }
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_SELECTED_SEARCH_NODES) {
            val node = stack.removeLast()
            visited++
            val stateDesc = node.stateDescription?.toString()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            @Suppress("DEPRECATION")
            val checked = node.isChecked
            val markedSelected = node.isSelected ||
                checked ||
                stateDesc.contains("selected") ||
                desc.startsWith("selected,") ||
                desc.contains(", selected")

            if (markedSelected) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { stack.addLast(it) }
            }
        }
        return null
    }

    private fun collectAncestors(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val list = ArrayList<AccessibilityNodeInfo>(MAX_ANCESTOR_HOPS)
        var current = node.parent
        var hops = 0
        while (current != null && hops < MAX_ANCESTOR_HOPS) {
            list.add(current)
            current = current.parent
            hops++
        }
        return list
    }

    private fun checkNonMessageRegion(
        source: AccessibilityNodeInfo,
        ancestors: List<AccessibilityNodeInfo>,
        screenHeightPx: Int
    ): String? {
        val sourceClass = source.className?.toString().orEmpty()
        if (sourceClass.endsWith("EditText")) {
            return "compose_edit_text"
        }
        if (isScrollableContainer(source)) {
            return "scrollable_list_itself"
        }

        val sourceId = source.viewIdResourceName.orEmpty().lowercase()
        if (NON_BODY_NODE_IDS.any { sourceId.contains(it) }) {
            return "non_body_view_id($sourceId)"
        }
        if (EXCLUDED_REGION_IDS.any { sourceId.contains(it) }) {
            return "excluded_source_id($sourceId)"
        }

        for (ancestor in ancestors) {
            val ancClass = ancestor.className?.toString().orEmpty()
            if (ancClass.endsWith("EditText")) {
                return "inside_edit_text"
            }
            val ancId = ancestor.viewIdResourceName.orEmpty().lowercase()
            val matchedExcluded = EXCLUDED_REGION_IDS.firstOrNull { ancId.contains(it) }
            if (matchedExcluded != null) {
                return "excluded_ancestor($matchedExcluded:$ancId)"
            }
            if (ancClass.contains("Toolbar", ignoreCase = true) ||
                ancClass.contains("ActionBar", ignoreCase = true)
            ) {
                return "inside_toolbar($ancClass)"
            }
        }

        val rect = Rect().also { source.getBoundsInScreen(it) }
        if (screenHeightPx > 0 && rect.bottom in 1..(screenHeightPx * 0.11f).toInt()) {
            val hasListAncestor = ancestors.any { isScrollableContainer(it) }
            if (!hasListAncestor) {
                return "top_header_region(bottom=${rect.bottom})"
            }
        }

        return null
    }

    private fun isScrollableContainer(node: AccessibilityNodeInfo): Boolean {
        val cls = node.className?.toString().orEmpty()
        val id = node.viewIdResourceName.orEmpty().lowercase()
        return node.isScrollable ||
            node.collectionInfo != null ||
            id == "message_list" ||
            id.endsWith("/message_list") ||
            cls.endsWith("RecyclerView") ||
            cls.endsWith("ListView") ||
            cls.endsWith("ScrollView") ||
            cls.endsWith("NestedScrollView")
    }

    private fun findBoundedContainer(
        source: AccessibilityNodeInfo,
        ancestors: List<AccessibilityNodeInfo>,
        screenHeightPx: Int
    ): AccessibilityNodeInfo {
        var best = source
        for (anc in ancestors.take(2)) {
            val rect = Rect().also { anc.getBoundsInScreen(it) }
            if (screenHeightPx > 0 && rect.height() > (screenHeightPx * 0.55f)) {
                break
            }
            if (anc.isClickable || anc.isLongClickable) {
                best = anc
            }
        }
        return best
    }

    private fun extractMessageCandidate(
        source: AccessibilityNodeInfo,
        itemContainer: AccessibilityNodeInfo,
        includeContainerSubtree: Boolean
    ): CandidateText? {
        val directText = source.text?.toString()?.trim().orEmpty()
        if (isValidSmsText(directText, source.viewIdResourceName.orEmpty())) {
            return CandidateText(
                value = directText,
                fromViewId = source.viewIdResourceName.orEmpty(),
                fromClass = source.className?.toString().orEmpty(),
                sourceKind = "source.text"
            )
        }

        if (includeContainerSubtree || itemContainer !== source || source.childCount > 0) {
            val candidates = ArrayList<CandidateText>()
            val visited = intArrayOf(0)
            collectSubtreeTextCandidates(itemContainer, depth = 0, visited = visited, out = candidates)

            val preferredById = candidates.firstOrNull {
                val id = it.fromViewId.lowercase()
                id.contains("message_text") || id.contains("message_body") || id.contains("body")
            }
            if (preferredById != null) return preferredById

            val bestTextChild = candidates.maxByOrNull { it.value.length }
            if (bestTextChild != null) return bestTextChild
        }

        val sourceDesc = source.contentDescription?.toString()?.trim().orEmpty()
        if (isValidSmsText(sourceDesc, source.viewIdResourceName.orEmpty())) {
            return CandidateText(
                value = sourceDesc,
                fromViewId = source.viewIdResourceName.orEmpty(),
                fromClass = source.className?.toString().orEmpty(),
                sourceKind = "source.contentDescription"
            )
        }

        val containerDesc = itemContainer.contentDescription?.toString()?.trim().orEmpty()
        if (itemContainer !== source && isValidSmsText(containerDesc, itemContainer.viewIdResourceName.orEmpty())) {
            return CandidateText(
                value = containerDesc,
                fromViewId = itemContainer.viewIdResourceName.orEmpty(),
                fromClass = itemContainer.className?.toString().orEmpty(),
                sourceKind = "container.contentDescription"
            )
        }

        return null
    }

    private fun collectSubtreeTextCandidates(
        node: AccessibilityNodeInfo,
        depth: Int,
        visited: IntArray,
        out: MutableList<CandidateText>
    ) {
        if (depth > MAX_SUBTREE_DEPTH || visited[0] >= MAX_SUBTREE_NODES) return
        visited[0]++

        val viewId = node.viewIdResourceName.orEmpty()
        val lowerId = viewId.lowercase()
        if (EXCLUDED_REGION_IDS.any { lowerId.contains(it) } ||
            NON_BODY_NODE_IDS.any { lowerId.contains(it) }
        ) {
            return
        }

        val cls = node.className?.toString().orEmpty()
        if (cls.endsWith("EditText")) return

        val text = node.text?.toString()?.trim().orEmpty()
        if (isValidSmsText(text, viewId)) {
            out.add(
                CandidateText(
                    value = text,
                    fromViewId = viewId,
                    fromClass = cls,
                    sourceKind = "itemSubtree.text"
                )
            )
        }

        for (i in 0 until node.childCount) {
            if (visited[0] >= MAX_SUBTREE_NODES) break
            val child = node.getChild(i) ?: continue
            collectSubtreeTextCandidates(child, depth + 1, visited, out)
        }
    }

    private fun dispatchExtractedSms(trigger: String, candidate: CandidateText) {
        val cleanText = candidate.value.trim()
        if (!isValidSmsText(cleanText, candidate.fromViewId)) return

        val normalized = cleanText.replace(Regex("\\s+"), " ")
        val now = SystemClock.elapsedRealtime()
        if (normalized == lastDispatchedNormalizedText &&
            (now - lastDispatchedElapsedMs) < DUPLICATE_DISPATCH_DEBOUNCE_MS
        ) {
            Log.d(TAG, "Debounced duplicate extraction ($trigger)")
            return
        }

        lastDispatchedNormalizedText = normalized
        lastDispatchedElapsedMs = now
        onMessageExtracted?.invoke(
            ExtractedSmsEvent(
                text = cleanText,
                trigger = trigger,
                matchClass = candidate.fromClass,
                matchViewId = candidate.fromViewId
            )
        )
    }

    private fun isValidSmsText(text: String, viewId: String): Boolean {
        if (text.isBlank()) return false
        val lowerId = viewId.lowercase()
        if (NON_BODY_NODE_IDS.any { lowerId.contains(it) } ||
            EXCLUDED_REGION_IDS.any { lowerId.contains(it) }
        ) {
            return false
        }
        val trimmed = text.trim()
        val normalized = trimmed.lowercase()
        if (normalized in METADATA_LABELS || normalized in ACTION_MENU_LABELS) return false
        if (TIME_ONLY_REGEX.matches(trimmed)) return false
        if (SELECTION_COUNT_REGEX.matches(trimmed)) return false
        return true
    }

    private fun previewForLog(value: String): String {
        if (value.isBlank()) return "<empty>"
        return "\"${value.replace("\n", "\\n")}\""
    }
}
