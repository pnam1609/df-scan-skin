package com.dfscan.fbotbridge

import android.view.accessibility.AccessibilityNodeInfo

/** Reads game-owned login states that require a person to continue. */
object LoginAccessibility {
    /**
     * Recognize the observed verification controls without interacting with them.
     * Takes ownership of [root] and recycles it and every acquired child node.
     */
    fun verificationRequired(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        fun walk(node: AccessibilityNodeInfo): Boolean {
            if (node.packageName?.toString() == "com.garena.game.df" &&
                node.isVisibleToUser && node.isEnabled &&
                node.className?.toString() == "android.widget.Button") {
                if (node.contentDescription?.toString() == "Retry the verification" ||
                    node.text?.toString() in setOf("Switch to the visual verification",
                        "Switch to the audio verification", "Reload the verification")) return true
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { if (walk(child)) return true } finally { child.recycle() }
            }
            return false
        }
        return try {
            root.packageName?.toString() == "com.garena.game.df" && walk(root)
        } finally { root.recycle() }
    }
}
