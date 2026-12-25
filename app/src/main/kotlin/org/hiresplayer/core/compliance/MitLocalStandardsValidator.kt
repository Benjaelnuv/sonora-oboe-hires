// SPDX-License-Identifier: MIT
package org.hiresplayer.core.compliance

import org.hiresplayer.core.ytmusic.YouTubeMusicConfig
import java.io.File

/** Summary of automated MIT open-source and local-only privacy compliance checks. */
data class ComplianceReport(
    val mitLicensePresent: Boolean,
    val spdxMissingFiles: List<String>,
    val defaultLocalOnlyVerified: Boolean,
    val telemetryFindings: List<String>,
    val forbiddenCoreAndroidImports: List<String>
) {
    val isCompliant: Boolean
        get() = mitLicensePresent &&
            spdxMissingFiles.isEmpty() &&
            defaultLocalOnlyVerified &&
            telemetryFindings.isEmpty() &&
            forbiddenCoreAndroidImports.isEmpty()
}

/**
 * Programmatic auditor enforcing MIT licensing, SPDX headers, local-only defaults,
 * zero telemetry endpoints, and pure Kotlin isolation in `org.hiresplayer.core`.
 */
object MitLocalStandardsValidator {

    private val TELEMETRY_PATTERNS = listOf(
        "google-analytics.com",
        "firebaseanalytics",
        "mixpanel.com",
        "sentry.io",
        "amplitude.com",
        "segment.io",
        "appsflyer.com",
        "crashlytics"
    )

    /** Checks whether a URI points strictly to local storage rather than a remote host. */
    fun isLocalUri(uri: String): Boolean {
        val trimmed = uri.trim().lowercase()
        if (trimmed.isEmpty()) return false
        return when {
            trimmed.startsWith("file://") -> true
            trimmed.startsWith("content://") -> true
            trimmed.startsWith("/") -> !trimmed.contains("/../") && !trimmed.endsWith("/..")
            trimmed.contains("://") -> false
            else -> !trimmed.split('/', '\\').any { it == ".." }
        }
    }

    /** Audits a project root directory on disk for MIT/SPDX/privacy/local-mode compliance. */
    fun auditRepository(projectRoot: File): ComplianceReport {
        val licenseFile = File(projectRoot, "LICENSE")
        val licenseOk = licenseFile.exists() &&
            licenseFile.readText(Charsets.UTF_8).contains("MIT License") &&
            licenseFile.readText(Charsets.UTF_8).contains("Permission is hereby granted, free of charge")

        val sourceDirs = listOf(
            File(projectRoot, "app/src/main/kotlin"),
            File(projectRoot, "app/src/main/cpp")
        )
        val missingSpdx = ArrayList<String>()
        val telemetryHits = ArrayList<String>()
        val coreAndroidImports = ArrayList<String>()

        for (dir in sourceDirs) {
            if (!dir.exists()) continue
            dir.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "cpp" || it.extension == "h") }
                .forEach { file ->
                    val content = file.readText(Charsets.UTF_8)
                    val rel = file.relativeTo(projectRoot).path
                    val firstLines = content.lineSequence().take(5).joinToString("\n")
                    if (!firstLines.contains("SPDX-License-Identifier: MIT")) {
                        missingSpdx.add(rel)
                    }
                    val lower = content.lowercase()
                    if (file.name != "MitLocalStandardsValidator.kt") {
                        for (pattern in TELEMETRY_PATTERNS) {
                            if (lower.contains(pattern)) {
                                telemetryHits.add("$rel -> $pattern")
                            }
                        }
                    }
                    if (rel.contains("org/hiresplayer/core/")) {
                        content.lineSequence().forEach { line ->
                            if (line.trimStart().startsWith("import android.")) {
                                coreAndroidImports.add("$rel -> $line")
                            }
                        }
                    }
                }
        }

        val defaultLocalOnly = YouTubeMusicConfig().localOnlyMode

        return ComplianceReport(
            mitLicensePresent = licenseOk,
            spdxMissingFiles = missingSpdx.sorted(),
            defaultLocalOnlyVerified = defaultLocalOnly,
            telemetryFindings = telemetryHits.sorted(),
            forbiddenCoreAndroidImports = coreAndroidImports.sorted()
        )
    }
}
