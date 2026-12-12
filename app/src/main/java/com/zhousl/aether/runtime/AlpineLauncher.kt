package com.zhousl.aether.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

// The 2.1.7 shared-root build installed a shell launcher at bin/proot. Package updates
// retain that file. Only this exact legacy build needs the shell instead of linker64.
private const val LegacyLauncherSha256 = "7e3661ac13d561fd7ee0c34ca99675074f16011b69e035ad613c47d7f671923f"
private const val DefaultAlpineLinker = "/system/bin/linker64"

internal fun alpineHostLauncher(file: File): String {
    if (file.length() != 5604L || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
        return DefaultAlpineLinker
    }
    val hash = runCatching {
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    }.getOrNull()
    return if (hash == LegacyLauncherSha256) "/system/bin/sh" else DefaultAlpineLinker
}
