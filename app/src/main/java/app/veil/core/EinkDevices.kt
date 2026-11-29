package app.veil.core

/** A conservative, local hint; never changes the user's settings without a tap. */
object EinkDevices {
    fun matches(manufacturer: String,brand: String,model: String): Boolean {
        val vendor = "$manufacturer $brand".lowercase(java.util.Locale.ROOT)
        if (listOf("onyx","boox","bigme","ireader","meebook","boyue","pocketbook").any(vendor::contains)) return true
        return "hisense" in vendor && Regex("(?i)(?:^|[ _-])(A[5679](?:CC|PRO)?|HI[ _-]?READER)(?:$|[ _-])").containsMatchIn(model)
    }
}
