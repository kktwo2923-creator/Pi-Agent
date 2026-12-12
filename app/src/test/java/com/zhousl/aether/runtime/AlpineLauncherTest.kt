package com.zhousl.aether.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlpineLauncherTest {
    private val project = listOf(File("."), File("..")).first { File(it, "scripts/android-chroot/proot.sh").isFile }

    @Test fun existingSharedRootKeepsItsOriginalLauncher() {
        val launcher = File(project, "scripts/android-chroot/proot.sh")
        assertEquals("/system/bin/sh", alpineHostLauncher(launcher))
    }

    @Test fun regularInstallsStillUseTheBundledNativeRuntime() {
        val launcher = File(project, "app/src/main/assets/runtimes/alpine/arm64-v8a/proot.bin")
        assertTrue(launcher.isFile)
        assertEquals("/system/bin/linker64", alpineHostLauncher(launcher))
    }

    @Test fun unknownOrLinkedScriptIsNotTreatedAsTheLegacyBuild() {
        val dir = Files.createTempDirectory("launcher-test").toFile()
        try {
            val original = File(project, "scripts/android-chroot/proot.sh").canonicalFile
            val unknown = File(dir, "proot")
            unknown.writeBytes(original.readBytes().also { it[it.lastIndex] = 35 })
            assertEquals("/system/bin/linker64", alpineHostLauncher(unknown))
            val link = File(dir, "linked")
            Files.createSymbolicLink(link.toPath(), original.toPath())
            assertEquals("/system/bin/linker64", alpineHostLauncher(link))
        } finally {
            dir.deleteRecursively()
        }
    }
}
