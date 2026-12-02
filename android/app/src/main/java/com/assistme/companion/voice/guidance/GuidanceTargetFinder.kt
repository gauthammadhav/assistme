package com.assistme.companion.voice.guidance

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Dynamically locates live Android UI targets (sliders and toggles) using AccessibilityNodeInfo
 * across SystemUI and Settings windows without ever relying on hardcoded coordinates.
 */
object GuidanceTargetFinder {

    private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    private const val SETTINGS_PACKAGE = "com.android.settings"
    private const val MAX_DEPTH = 20
    private const val MAX_NODES_PER_WINDOW = 600

    data class TargetMatch(
        val rect: Rect,
        val isChecked: Boolean?,
        val debugLabel: String
    )

    private data class Candidate(
        val score: Int,
        val rect: Rect,
        val isChecked: Boolean?,
        val debugLabel: String
    )

    fun findTarget(
        targetElement: String,
        windows: List<AccessibilityWindowInfo>,
        activeWindowRoot: AccessibilityNodeInfo?,
        screenWidthPx: Int
    ): TargetMatch? {
        val roots = collectCandidateRoots(windows, activeWindowRoot)
        if (roots.isEmpty()) return null

        val candidates = ArrayList<Candidate>()
        for (root in roots) {
            val pkg = root.packageName?.toString().orEmpty()
            val visited = intArrayOf(0)
            traverse(
                node = root,
                depth = 0,
                visited = visited,
                pkg = pkg,
                targetElement = targetElement,
                screenWidthPx = screenWidthPx,
                out = candidates
            )
        }

        val best = candidates.maxWithOrNull(
            compareBy<Candidate> { it.score }
                .thenBy { it.rect.width() }
        ) ?: return null

        return TargetMatch(
            rect = best.rect,
            isChecked = best.isChecked,
            debugLabel = best.debugLabel
        )
    }

    private fun collectCandidateRoots(
        windows: List<AccessibilityWindowInfo>,
        activeWindowRoot: AccessibilityNodeInfo?
    ): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        for (win in windows) {
            val root = win.root ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg == SYSTEM_UI_PACKAGE || pkg == SETTINGS_PACKAGE || pkg.contains("settings")) {
                out.add(root)
            }
        }
        if (out.isEmpty() && activeWindowRoot != null) {
            val pkg = activeWindowRoot.packageName?.toString().orEmpty()
            if (pkg == SYSTEM_UI_PACKAGE || pkg == SETTINGS_PACKAGE || pkg.contains("settings")) {
                out.add(activeWindowRoot)
            }
        }
        return out
    }

    private fun traverse(
        node: AccessibilityNodeInfo,
        depth: Int,
        visited: IntArray,
        pkg: String,
        targetElement: String,
        screenWidthPx: Int,
        out: MutableList<Candidate>
    ) {
        if (depth > MAX_DEPTH || visited[0] >= MAX_NODES_PER_WINDOW) return
        visited[0]++

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val visible = node.isVisibleToUser && rect.width() > 16 && rect.height() > 16

        if (visible) {
            when (targetElement) {
                "BRIGHTNESS_SLIDER" -> scoreBrightnessSlider(node, pkg, rect, screenWidthPx, out)
                "VOLUME_SLIDER" -> scoreVolumeSlider(node, rect, screenWidthPx, out)
                "WIFI_TOGGLE" -> scoreToggle(node, rect, keywords = listOf("wi-fi", "wifi"), out = out)
                "BLUETOOTH_TOGGLE" -> scoreToggle(node, rect, keywords = listOf("bluetooth"), out = out)
            }
        }

        for (i in 0 until node.childCount) {
            if (visited[0] >= MAX_NODES_PER_WINDOW) break
            val child = node.getChild(i) ?: continue
            traverse(child, depth + 1, visited, pkg, targetElement, screenWidthPx, out)
        }
    }

    private fun scoreBrightnessSlider(
        node: AccessibilityNodeInfo,
        pkg: String,
        rect: Rect,
        screenWidthPx: Int,
        out: MutableList<Candidate>
    ) {
        val cls = node.className?.toString().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        val stateDesc = node.stateDescription?.toString()?.lowercase().orEmpty()
        val text = node.text?.toString()?.lowercase().orEmpty()

        val isSeekBar = cls.endsWith("SeekBar") || node.rangeInfo != null
        val isWideEnough = rect.width() >= maxOf(120, (screenWidthPx * 0.25f).toInt())
        if (!isSeekBar && !id.contains("brightness") && !id.contains("slider")) return
        if (!isWideEnough || rect.height() > 360) return

        var score = 0
        if (isSeekBar) score += 4
        if (pkg == SYSTEM_UI_PACKAGE) score += 2
        if (id.contains("brightness") || id.contains("toggle_slider")) score += 5
        if (desc.contains("brightness") || stateDesc.contains("brightness") || text.contains("brightness")) {
            score += 5
        }
        if (hasAncestorMatching(node, 3) { anc ->
                val aId = anc.viewIdResourceName?.lowercase().orEmpty()
                val aDesc = anc.contentDescription?.toString()?.lowercase().orEmpty()
                aId.contains("brightness") || aDesc.contains("brightness")
            }
        ) {
            score += 4
        }

        if (score >= 7) {
            out.add(
                Candidate(
                    score = score,
                    rect = Rect(rect),
                    isChecked = null,
                    debugLabel = "$cls#$id($rect)"
                )
            )
        }
    }

    private fun scoreVolumeSlider(
        node: AccessibilityNodeInfo,
        rect: Rect,
        screenWidthPx: Int,
        out: MutableList<Candidate>
    ) {
        val cls = node.className?.toString().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        val stateDesc = node.stateDescription?.toString()?.lowercase().orEmpty()

        val isSeekBar = cls.endsWith("SeekBar") || node.rangeInfo != null
        if (!isSeekBar) return
        if (rect.width() < maxOf(100, (screenWidthPx * 0.20f).toInt()) || rect.height() > 360) return

        val contextText = collectNearbyLabels(node).lowercase()
        var score = 3
        if (desc.contains("media") || stateDesc.contains("media") || contextText.contains("media")) {
            score += 6
        } else if (desc.contains("music") || contextText.contains("music")) {
            score += 5
        }
        if (desc.contains("volume") || id.contains("volume") || id.contains("slider") || contextText.contains("volume")) {
            score += 3
        }
        // Avoid matching ring/alarm sliders ahead of media when unlabeled
        if (desc.contains("ring") || desc.contains("alarm") || desc.contains("call")) {
            score -= 4
        }

        if (score >= 4) {
            out.add(
                Candidate(
                    score = score,
                    rect = Rect(rect),
                    isChecked = null,
                    debugLabel = "$cls#$id($contextText)"
                )
            )
        }
    }

    private fun scoreToggle(
        node: AccessibilityNodeInfo,
        rect: Rect,
        keywords: List<String>,
        out: MutableList<Candidate>
    ) {
        val cls = node.className?.toString().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val isSwitchWidget = cls.endsWith("Switch") ||
            cls.endsWith("CheckBox") ||
            cls.endsWith("ToggleButton") ||
            (node.isCheckable && node.isClickable)

        if (!isSwitchWidget && !node.isClickable) return

        val selfText = listOfNotNull(
            node.text?.toString(),
            node.contentDescription?.toString(),
            node.stateDescription?.toString(),
            id
        ).joinToString(" ").lowercase()

        val nearbyText = collectNearbyLabels(node).lowercase()
        val combined = "$selfText $nearbyText"
        val matchesKeyword = keywords.any { combined.contains(it) }
        if (!matchesKeyword) return

        var score = if (isSwitchWidget) 10 else 5
        if (selfText.let { t -> keywords.any { t.contains(it) } }) score += 3
        if (rect.width() in 24..350 && isSwitchWidget) score += 2

        @Suppress("DEPRECATION")
        val checkedState = if (node.isCheckable) node.isChecked else null

        out.add(
            Candidate(
                score = score,
                rect = Rect(rect),
                isChecked = checkedState,
                debugLabel = "$cls#$id($rect)"
            )
        )
    }

    private fun hasAncestorMatching(
        node: AccessibilityNodeInfo,
        maxHops: Int,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): Boolean {
        var cur = node.parent
        var hops = 0
        while (cur != null && hops < maxHops) {
            if (predicate(cur)) return true
            cur = cur.parent
            hops++
        }
        return false
    }

    private fun collectNearbyLabels(node: AccessibilityNodeInfo): String {
        val labels = ArrayList<String>()
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { labels.add(it) }

        val parent = node.parent ?: return labels.joinToString(" ")
        for (i in 0 until parent.childCount) {
            val sibling = parent.getChild(i) ?: continue
            sibling.text?.toString()?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
            sibling.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
        }
        val grandParent = parent.parent
        if (grandParent != null) {
            for (i in 0 until grandParent.childCount) {
                val uncle = grandParent.getChild(i) ?: continue
                uncle.text?.toString()?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
                for (j in 0 until uncle.childCount) {
                    val cousin = uncle.getChild(j) ?: continue
                    cousin.text?.toString()?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
                }
            }
        }
        return labels.joinToString(" ")
    }
}
