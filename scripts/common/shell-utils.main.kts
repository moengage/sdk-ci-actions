#!/usr/bin/env kotlin

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * Executes the provided command in working directory on the bash shell.
 */
fun executeCommandOnShell(command: String, directory: String? = null): Int {
    println("::info:: Directory: $directory")
    println("::info:: Executing command: $command")
    val process = if (directory == null) {
        ProcessBuilder("/bin/bash", "-c", command).inheritIO()
    } else {
        ProcessBuilder("/bin/bash", "-c", command).inheritIO()
            .directory(File(directory))
    }.start()
    return process.waitFor()
}

/**
 * Executes the provided command in working directory on the bash shell and exits the script if the command fails (non-zero exit code).
 */
fun executeCommandOrExitOnFailure(command: String, directory: String? = null) {
    val exitCode = executeCommandOnShell(command, directory)
    if (exitCode != 0) {
        println("::error::Command failed: $command (exit code: $exitCode)")
        kotlin.system.exitProcess(exitCode)
    }
}

/**
 * Executes the given command on bash shell and returns the output as a string.
 */
fun executeShellCommandWithStringOutput(command: String, directory: String? = null): String {
    val process = if (directory == null) {
        ProcessBuilder("/bin/bash", "-c", command)
    } else {
        ProcessBuilder("/bin/bash", "-c", command)
            .directory(File(directory))
    }.start()
    val reader = BufferedReader(InputStreamReader(process.inputStream))
    var line: String?
    val builder = StringBuilder()
    while (reader.readLine().also { line = it } != null) {
        builder.append(line).append(System.lineSeparator())
    }
    return builder.toString().trim()
}
