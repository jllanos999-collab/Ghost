package com.ghostdropship.app

enum class Provider(val label: String, val models: List<String>) {
    GEMINI("Gemini", listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite")),
    CLAUDE("Claude", listOf("claude-sonnet-5-5", "claude-haiku-5-5", "claude-opus-5-5"));

    val defaultModel: String get() = models.first()

    companion object {
        fun from(name: String?): Provider = entries.firstOrNull { it.name == name } ?: GEMINI
    }
}

data class UiNode(
    val id: String,
    val text: String,
    val desc: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    fun contains(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom
    val area: Long get() = (right - left).toLong() * (bottom - top).toLong()
}

data class ScreenSnapshot(
    val packageName: String,
    val nodes: List<UiNode>,
    val treeJson: String,
    val imageBase64: String?,
    val screenW: Int,
    val screenH: Int,
    val imageW: Int,
    val imageH: Int
)

data class ProductData(
    val name: String = "",
    val url: String = "",
    val price: String = "",
    val notes: String = ""
)

data class AgentDecision(
    val action: String,
    val x: Float?,
    val y: Float?,
    val text: String,
    val product: ProductData?,
    val reason: String
)
