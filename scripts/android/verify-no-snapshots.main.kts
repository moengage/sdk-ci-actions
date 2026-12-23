#!/usr/bin/env kotlin

@file:Import("./snapshot-verification.main.kts")

import kotlin.system.exitProcess

/**
 * CLI entry point for the SNAPSHOT dependency check, used by the
 * `android-verify-no-snapshots` composite action and runnable directly for local checks:
 *
 *   kotlin scripts/android/verify-no-snapshots.main.kts                     # scan cwd
 *   kotlin scripts/android/verify-no-snapshots.main.kts sdk/cards/android   # scan roots
 *
 * With no arguments the whole working directory is scanned; node_modules, build output
 * and other generated directories are skipped by the scanner itself, so this stays fast
 * and needs no per-repository configuration.
 */
private val roots = if (args.isEmpty()) setOf(".") else args.toSet()

exitProcess(verifyNoSnapshotDependencies(roots))
