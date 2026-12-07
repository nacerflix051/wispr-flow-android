package com.flow.voice

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class TextInjectorService : AccessibilityService() {
    companion object {
        var instance: TextInjectorService? = null

        fun injectText(text: String): Boolean {
            val service = instance ?: return false
            val rootNode = service.rootInActiveWindow ?: return false
            val focusedNode = rootNode.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false

            val currentText = focusedNode.text?.toString() ?: ""
            val selectionStart = focusedNode.textSelectionStart.coerceAtLeast(0)
            val newText = if (currentText.isNotEmpty() && selectionStart <= currentText.length) {
                StringBuilder(currentText).insert(selectionStart, text).toString()
            } else {
                text
            }

            val arguments = Bundle()
            arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
            return focusedNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
