package com.example.mira

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView

class Screen : AccessibilityService() {
    companion object { var me: Screen? = null }
    private var bubble: ImageView? = null

    override fun onServiceConnected() { me = this; showBubble() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { removeBubble(); me = null; return false }

    fun showBubble() {
        removeBubble()
        if (!getSharedPreferences("mira", MODE_PRIVATE).getBoolean("bubble", true)) return
        val size = (60 * resources.displayMetrics.density).toInt()
        bubble = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            contentDescription = "Mira"
            setOnClickListener {
                startActivity(Intent(this@Screen, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("listen", true))
            }
        }
        val params = WindowManager.LayoutParams(size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        getSystemService(WindowManager::class.java).addView(bubble, params)
    }

    private fun removeBubble() {
        bubble?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        bubble = null
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        val pkg = root.packageName?.toString().orEmpty()
        if (listOf("bank", "pay", "bkash", "nagad", "wallet").any { pkg.contains(it, true) }) return emptyList()
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo) {
            if (out.size > 300 || n.isPassword) return
            if (n.isVisibleToUser) out.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        walk(root)
        return out
    }

    private fun label(n: AccessibilityNodeInfo) = (n.text ?: n.contentDescription)?.toString().orEmpty()

    fun read() = nodes().map { label(it) }.filter { it.isNotBlank() }.distinct().joinToString(". ").take(3000)

    fun tap(word: String): Boolean {
        var n = nodes().firstOrNull { label(it).contains(word, true) }
        while (n != null && !n.isClickable) n = n.parent
        return n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    fun write(text: String): Boolean {
        val field = nodes().firstOrNull { it.isEditable && it.isFocused } ?: nodes().firstOrNull { it.isEditable }
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return field?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) == true
    }

    fun scroll(down: Boolean) = nodes().firstOrNull { it.isScrollable }?.performAction(
        if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
}
