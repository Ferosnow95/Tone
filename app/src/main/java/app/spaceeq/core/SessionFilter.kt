package app.spaceeq.core

/**
 * Which audio clients Tone leaves alone. Android uids are userId * 100000 + appId, and appIds below 10000 belong to the
 * system (1000 is "android"). Comparing the whole uid misses system clients that run for a secondary user or profile
 * (for example 1001000), so the appId is what is checked, on every discovery path.
 */
object SessionFilter {
    const val SYSTEM_UID = 1000
    const val FIRST_APP_ID = 10000
    const val PER_USER = 100000
    private val SYSTEM_PKGS = setOf("android", "system", "root", "audioserver", "mediaserver")

    fun appId(uid: Int): Int = if (uid < 0) uid else uid % PER_USER

    /** True for system clients: appId below 10000, or a package name that is the system itself. */
    fun isSystem(uid: Int?, pkg: String?): Boolean {
        if (uid != null && uid >= 0 && appId(uid) < FIRST_APP_ID) return true
        if (pkg == null) return false
        if (pkg in SYSTEM_PKGS) return true
        if (pkg.startsWith("uid:")) pkg.removePrefix("uid:").toIntOrNull()?.let { return it >= 0 && appId(it) < FIRST_APP_ID }
        return false
    }

    fun isSystemPkg(pkg: String?) = isSystem(null, pkg)
}
