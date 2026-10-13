package cn.edu.ustc.scheduler.update

/** Why an update cannot be declined. */
enum class ForceReason { SECURITY, MAJOR }

/** A version newer than the installed one, with the notes of every release since, newest first. */
data class UpdateOffer(
    val manifest: UpdateManifest,
    val pending: List<ReleaseNotes>,
    val force: ForceReason?,
) {
    val versionCode: Int get() = manifest.versionCode
    val versionName: String get() = manifest.versionName
    val forced: Boolean get() = force != null
}

object UpdatePolicy {
    /**
     * The offer for an installed version, or null when [manifest] is not newer. The update is
     * mandatory when any release since the installed one is marked security or major, or when the
     * first number of the version name goes up (0.x → 1.0), so the publisher cannot forget it.
     */
    fun offer(manifest: UpdateManifest, installedCode: Int, installedName: String): UpdateOffer? {
        if (manifest.versionCode <= installedCode) return null
        val pending = manifest.releases
            .filter { it.versionCode in (installedCode + 1)..manifest.versionCode }
            .sortedByDescending { it.versionCode }
        val force = when {
            pending.any { it.security } -> ForceReason.SECURITY
            pending.any { it.major } || major(manifest.versionName) > major(installedName) -> ForceReason.MAJOR
            else -> null
        }
        return UpdateOffer(manifest, pending, force)
    }

    /**
     * Whether to pop up the offer on launch. "跳过此版本" stores the skipped version code; a later
     * version prompts again, and a mandatory update ignores the skip.
     */
    fun shouldPrompt(offer: UpdateOffer, skippedCode: Int): Boolean = offer.forced || offer.versionCode > skippedCode

    internal fun major(versionName: String): Int =
        versionName.trim().removePrefix("v").removePrefix("V").substringBefore('.').toIntOrNull() ?: 0
}
