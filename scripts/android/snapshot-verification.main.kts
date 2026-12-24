#!/usr/bin/env kotlin

/**
 * Detects SNAPSHOT dependencies in Gradle build files.
 *
 * Platform agnostic by design:
 *  - pure JVM file APIs, no shell-outs, so behaviour is identical on ubuntu / macos /
 *    windows runners;
 *  - callers pass the directories to scan, so nothing here is specific to React-Native,
 *    Flutter, Cordova or any other hybrid repo.
 *
 * A snapshot is reported in three ways, because a literal `-SNAPSHOT` string is often
 * NOT present on the dependency line itself:
 *
 *  1. LITERAL_VERSION      implementation("com.moengage:core:1.2.0-SNAPSHOT")
 *                          moengageNativeBOMVersion = "2.3.0-SNAPSHOT"
 *  2. RESOLVED_PROPERTY    platform("com.moengage:android-bom:$moengageNativeBOMVersion")
 *                          where the property resolves to a -SNAPSHOT value, possibly
 *                          from a sibling *.gradle file or an ancestor gradle.properties
 *  3. SNAPSHOT_REPOSITORY  maven { url "https://.../repositories/snapshots/" }
 *                          a snapshot repo is how snapshots get resolved at all, so its
 *                          presence in a release build is itself a finding
 *
 * Entry points:
 *   findSnapshotDependencies(roots)      -> List<SnapshotFinding>   (no output, no exit)
 *   verifyNoSnapshotDependencies(roots)  -> Int exit code, prints a report
 */

import java.io.File

private val SNAPSHOT_SUFFIX = "-SNAPSHOT"

/** Third-party sources and build output — never scanned. */
private val ignoredDirectoryNames = setOf(
    "node_modules", "build", ".gradle", ".git", ".idea", "Pods", "DerivedData", "vendor"
)

/** How many times a property value may itself reference another property. */
private val MAX_PROPERTY_RESOLUTION_DEPTH = 5

private val propertyAssignmentRegex =
    Regex("""([A-Za-z_][A-Za-z0-9_.\-]*)\s*=\s*["']([^"']*)["']""")

/** Kotlin-DSL form: extra.set("key", "value") / set("key", "value") */
private val extraSetRegex =
    Regex("""set\(\s*["']([^"']+)["']\s*,\s*["']([^"']*)["']\s*\)""")

/** gradle.properties form: key=value (unquoted, value runs to end of line) */
private val propertiesFileLineRegex =
    Regex("""^\s*([A-Za-z_][A-Za-z0-9_.\-]*)\s*[=:]\s*(.+?)\s*$""")

/** $prop or ${prop} */
private val propertyReferenceRegex =
    Regex("""\$\{?([A-Za-z_][A-Za-z0-9_.]*)\}?""")

/** A repository URL that serves snapshots. */
private val snapshotRepositoryRegex =
    Regex("""["'][^"']*://[^"']*snapshot[^"']*["']""", RegexOption.IGNORE_CASE)

enum class SnapshotFindingKind { LITERAL_VERSION, RESOLVED_PROPERTY, SNAPSHOT_REPOSITORY }

data class SnapshotFinding(
    val kind: SnapshotFindingKind,
    val filePath: String,
    val lineNumber: Int,
    val line: String,
    val detail: String
)

private fun File.isGradleBuildFile(): Boolean =
    name.endsWith(".gradle") || name.endsWith(".gradle.kts")

private fun File.isGradlePropertiesFile(): Boolean = name == "gradle.properties"

/**
 * Removes `//` line comments and `/* */` block comments, so that a commented-out
 * snapshot dependency is not reported.
 *
 * Quoted strings are tracked, otherwise the `//` inside a URL such as
 * "https://oss.sonatype.org/..." would be mistaken for a comment and the snapshot
 * repository check would never fire.
 *
 * @return the code with comments removed, and whether a block comment is still open.
 */
private fun stripComments(rawLine: String, insideBlockComment: Boolean): Pair<String, Boolean> {
    val code = StringBuilder()
    var inBlockComment = insideBlockComment
    var quoteChar: Char? = null
    var index = 0
    while (index < rawLine.length) {
        val char = rawLine[index]
        val nextChar = if (index + 1 < rawLine.length) rawLine[index + 1] else '\u0000'
        when {
            inBlockComment -> if (char == '*' && nextChar == '/') {
                inBlockComment = false
                index++
            }

            quoteChar != null -> {
                code.append(char)
                if (char == quoteChar && rawLine.getOrNull(index - 1) != '\\') quoteChar = null
            }

            char == '"' || char == '\'' -> {
                quoteChar = char
                code.append(char)
            }

            char == '/' && nextChar == '/' -> return code.toString() to false

            char == '/' && nextChar == '*' -> {
                inBlockComment = true
                index++
            }

            else -> code.append(char)
        }
        index++
    }
    return code.toString() to inBlockComment
}

/**
 * Version properties visible to [buildFile]:
 *  - the build file itself (`ext { moengageNativeBOMVersion = "2.3.0" }`)
 *  - sibling *.gradle files in the same directory (e.g. moengage-dependency-helper.gradle)
 *  - gradle.properties in that directory and every ancestor up to [root]
 *
 * Nearest definition wins, so a module-level value overrides an inherited one.
 */
private fun visiblePropertiesFor(buildFile: File, root: File): Map<String, String> {
    val properties = mutableMapOf<String, String>()

    // Walk from the outermost ancestor inwards so nearer files overwrite farther ones.
    val directories = mutableListOf<File>()
    var directory: File? = buildFile.parentFile
    while (directory != null) {
        directories.add(directory)
        if (directory.canonicalPath == root.canonicalPath) break
        directory = directory.parentFile
    }
    for (dir in directories.reversed()) {
        dir.resolve("gradle.properties")
            .takeIf { it.isFile }
            ?.let { properties.putAll(readPropertiesFile(it)) }
    }

    buildFile.parentFile?.listFiles()
        ?.filter { it.isFile && it.isGradleBuildFile() && it != buildFile }
        ?.sortedBy { it.name }
        ?.forEach { properties.putAll(readGradleAssignments(it)) }

    properties.putAll(readGradleAssignments(buildFile))
    return properties
}

private fun readPropertiesFile(file: File): Map<String, String> =
    file.readLines()
        .filterNot { it.trimStart().startsWith("#") || it.trimStart().startsWith("!") }
        .mapNotNull { propertiesFileLineRegex.find(it) }
        .associate { it.groupValues[1] to it.groupValues[2] }

private fun readGradleAssignments(file: File): Map<String, String> {
    val assignments = mutableMapOf<String, String>()
    var inBlockComment = false
    file.readLines().forEach { rawLine ->
        val (code, stillInBlockComment) = stripComments(rawLine, inBlockComment)
        inBlockComment = stillInBlockComment
        propertyAssignmentRegex.findAll(code).forEach {
            assignments[it.groupValues[1]] = it.groupValues[2]
        }
        extraSetRegex.findAll(code).forEach {
            assignments[it.groupValues[1]] = it.groupValues[2]
        }
    }
    return assignments
}

/** Resolves [key], following property-to-property references a bounded number of times. */
private fun resolveProperty(key: String, properties: Map<String, String>): String? {
    var value = properties[key] ?: return null
    repeat(MAX_PROPERTY_RESOLUTION_DEPTH) {
        val reference = propertyReferenceRegex.find(value) ?: return value
        val referenced = properties[reference.groupValues[1]] ?: return value
        value = value.replaceRange(reference.range, referenced)
    }
    return value
}

private fun scanFile(file: File, root: File): List<SnapshotFinding> {
    val findings = mutableListOf<SnapshotFinding>()
    val properties =
        if (file.isGradlePropertiesFile()) emptyMap() else visiblePropertiesFor(file, root)
    var inBlockComment = false

    file.readLines().forEachIndexed { index, rawLine ->
        val (code, stillInBlockComment) =
            if (file.isGradlePropertiesFile()) {
                // .properties uses # / ! for comments, which readPropertiesFile filters.
                val isComment = rawLine.trimStart().startsWith("#") || rawLine.trimStart().startsWith("!")
                (if (isComment) "" else rawLine) to false
            } else {
                stripComments(rawLine, inBlockComment)
            }
        inBlockComment = stillInBlockComment
        if (code.isBlank()) return@forEachIndexed

        val lineNumber = index + 1
        val trimmedLine = rawLine.trim()

        if (code.contains(SNAPSHOT_SUFFIX, ignoreCase = true)) {
            findings += SnapshotFinding(
                kind = SnapshotFindingKind.LITERAL_VERSION,
                filePath = file.path,
                lineNumber = lineNumber,
                line = trimmedLine,
                detail = "declares a $SNAPSHOT_SUFFIX version"
            )
        } else {
            // No literal, so check whether an interpolated property resolves to one.
            propertyReferenceRegex.findAll(code)
                .map { it.groupValues[1] }
                .distinct()
                .forEach { key ->
                    val value = resolveProperty(key, properties)
                    if (value != null && value.contains(SNAPSHOT_SUFFIX, ignoreCase = true)) {
                        findings += SnapshotFinding(
                            kind = SnapshotFindingKind.RESOLVED_PROPERTY,
                            filePath = file.path,
                            lineNumber = lineNumber,
                            line = trimmedLine,
                            detail = "\$$key resolves to \"$value\""
                        )
                    }
                }
        }

        if (snapshotRepositoryRegex.containsMatchIn(code)) {
            findings += SnapshotFinding(
                kind = SnapshotFindingKind.SNAPSHOT_REPOSITORY,
                filePath = file.path,
                lineNumber = lineNumber,
                line = trimmedLine,
                detail = "declares a snapshot repository"
            )
        }
    }
    return findings
}

/**
 * Scans every Gradle build file and gradle.properties under each of [roots].
 *
 * Missing roots are reported as warnings rather than failures, so a repo that does not
 * ship every module still passes.
 */
fun findSnapshotDependencies(roots: Set<String>): List<SnapshotFinding> {
    val findings = mutableListOf<SnapshotFinding>()
    for (rootPath in roots) {
        val root = File(rootPath)
        if (!root.exists()) {
            println("::warning::snapshot check: path not found, skipping: $rootPath")
            continue
        }
        root.walkTopDown()
            .onEnter { it.name !in ignoredDirectoryNames }
            .filter { it.isFile && (it.isGradleBuildFile() || it.isGradlePropertiesFile()) }
            .forEach { findings += scanFile(it, root) }
    }
    return findings.distinctBy { "${it.filePath}:${it.lineNumber}:${it.kind}" }
        .sortedWith(compareBy({ it.filePath }, { it.lineNumber }))
}

/**
 * Scans [roots] and prints a report.
 *
 * @return 0 when no snapshot is found, 1 otherwise — pass this to exitProcess so the
 *         GitHub Actions step fails.
 */
fun verifyNoSnapshotDependencies(roots: Set<String>): Int {
    println("Checking for SNAPSHOT dependencies in: ${roots.sorted().joinToString(", ")}")
    val findings = findSnapshotDependencies(roots)

    if (findings.isEmpty()) {
        println("No SNAPSHOT dependencies found.")
        return 0
    }

    println()
    println("Found ${findings.size} SNAPSHOT reference(s):")
    findings.groupBy { it.filePath }.forEach { (filePath, fileFindings) ->
        println()
        println("  $filePath")
        fileFindings.forEach {
            println("    line ${it.lineNumber}  [${it.kind}] ${it.detail}")
            println("        ${it.line}")
        }
    }
    println()

    // Annotate the PR diff. Emitted after the human-readable report so the log reads well.
    findings.forEach {
        println(
            "::error file=${it.filePath},line=${it.lineNumber}," +
                "title=SNAPSHOT dependency::${it.detail} -> ${it.line}"
        )
    }

    println("SNAPSHOT dependencies must be replaced with released versions before merging.")
    return 1
}
