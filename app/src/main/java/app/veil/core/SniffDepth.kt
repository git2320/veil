package app.veil.core

import app.veil.R
enum class SniffDepth(@param:androidx.annotation.StringRes private val labelId: Int) {
    BASIC(R.string.ui_basic), STANDARD(R.string.ui_standard), DEEP(R.string.ui_deep),
    ;
    val label: String get() = tr(labelId)


    companion object {
        fun from(value: Int) = entries.getOrNull(value) ?: STANDARD
    }
}
