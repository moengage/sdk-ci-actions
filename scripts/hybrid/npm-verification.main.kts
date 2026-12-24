#!/usr/bin/env kotlin

@file:Import("../common/shell-utils.main.kts")

import kotlin.system.exitProcess

val sampleAppDirectory = "SampleApp"
val expoSampleAppDirectory = "ExpoSampleApp"
val spmSampleAppDirectory = "SpmSampleApp"
val expoPluginPath = "sdk/expo"
val androidAppDirectory = "android"
val iOSAppDirectory = "ios"

val workingDirectory = executeShellCommandWithStringOutput("pwd")
println(workingDirectory)

/**
 * Verify the react-native plugins
 
 * Verification:
 *  1. Install
 *  2. Testcases
 *  3. Tsc Configuration
 * SampleApp
 *  1. Android
 *  2. iOS
 */
fun verifyPullRequest(plugins: Set<String>, coreModule: String, platform: PLATFORM) {
    when (platform) {
        PLATFORM.HYBRID -> {
            verifyPlugins(plugins, coreModule)
        }


        PLATFORM.ANDROID_SAMPLE -> {
            setupSampleApp(plugins)
            verifyAndroidSampleApp("$workingDirectory/$sampleAppDirectory/$androidAppDirectory")
        }

        PLATFORM.ANDROID_EXPO -> {
            setupExpoSampleApp(plugins)
            verifyAndroidSampleApp("$workingDirectory/$expoSampleAppDirectory/$androidAppDirectory")
        }

        PLATFORM.IOS -> {
            // SwiftPM sample first: one build, fails fast on Package.swift /
            // autolinking breakage before the CocoaPods configurations.
            verifySpmSampleApp()
            setupSampleApp(plugins)
            verifyIosSampleApp()
        }
    }
}

fun verifyPlugins(plugins: Set<String>, coreModule: String) {
    plugins.forEach { module ->
        println("::group::Verifying: $module")
        val moduleDirectory = "$workingDirectory/$module"
        executeCommandOrExitOnFailure("npm install", moduleDirectory)
        if (module != coreModule)
            executeCommandOrExitOnFailure("install-local ./../core", moduleDirectory)

        if (executeCommandOnShell("npm test", moduleDirectory) != 0) {
            println("::error::Test Cases Failed: $module")
            exitProcess(1)
        }

        if (executeCommandOnShell("tsc --noEmit", moduleDirectory) != 0) {
            println("::error::Typescript Config Failed: $module")
            exitProcess(1)
        }

        println("::notice::Verified: $module")
        println("::endgroup::")
    }
}

fun setupExpoSampleApp(plugins: Set<String>) {
    val isPrebuildCached = System.getenv("EXPO_PREBUILD_CACHED") == "true"
    if (!isPrebuildCached) {
        setupExpoPlugins()
    }

    println("Setting up ExpoSampleApp")
    if (!isPrebuildCached) {
        executeCommandOrExitOnFailure(getInstallLocalCommand(plugins), "$workingDirectory/$expoSampleAppDirectory")
        executeCommandOrExitOnFailure("npx expo prebuild", "$workingDirectory/$expoSampleAppDirectory")
    }
}

fun setupSampleApp(plugins: Set<String>) {
    println("Setting up SampleApp")
    executeCommandOrExitOnFailure(getInstallLocalCommand(plugins, setOf(expoPluginPath)), "$workingDirectory/$sampleAppDirectory")
    createLocalPropertiesFile("$workingDirectory/$sampleAppDirectory/$androidAppDirectory")
}

fun setupExpoPlugins() {
    println("Setting up plugins")
    executeCommandOrExitOnFailure("npm install", "$workingDirectory/$expoPluginPath")
    executeCommandOrExitOnFailure("npm run build", "$workingDirectory/$expoPluginPath")
}

/**
 * Verify the Android SampleApp
 */
fun verifyAndroidSampleApp(directory: String) {
    println("::group::Verifying: $directory")
    executeCommandOrExitOnFailure("./gradlew assembleDebug -q", directory)
    println("::notice::Verified: $directory")
    println("::endgroup::")
}

/**
 * Verify the iOS SampleApp
 */
fun verifyIosSampleApp() {
    println("::group::Verifying: SampleApp/iOS")
    // Remove Podfile Lock
    val removePodfileLockResult =
        executeCommandOnShell("rm -f Podfile.lock", "$workingDirectory/$sampleAppDirectory/$iOSAppDirectory")
    if (removePodfileLockResult != 0) {
        println("::error::Failed to delete Podfile.lock")
        exitProcess(1)
    }

    // Update the pod repository
    val updateRepoResult =
        executeCommandOnShell("pod repo update", "$workingDirectory/$sampleAppDirectory/$iOSAppDirectory")
    if (updateRepoResult != 0) {
        println("::error::Failed to update pod repo")
        exitProcess(1)
    }

    val podConfigurations = arrayOf(
        Pair("", "SampleApps")
    )

    for ((podConfiguration, scheme) in podConfigurations) {
        // delete derived data
        executeCommandOnShell("rm -rf ~/Library/Developer/Xcode/DerivedData")

        // install pods
        if (executeCommandOnShell(
                "NO_FLIPPER=1 $podConfiguration pod install",
                "$workingDirectory/$sampleAppDirectory/$iOSAppDirectory"
            ) != 0
        ) {
            println("::error::iOS Pod install Failed for configuration $podConfiguration")
            exitProcess(1)
        }

        if (executeCommandOnShell(
                "xcodebuild -workspace SampleApp.xcworkspace " +
                        "-configuration Debug " +
                        "-scheme $scheme " +
                        "-sdk iphonesimulator " +
                        "-destination \"generic/platform=iOS Simulator\" " +
                        "ARCHS=\"arm64\" " +
                        "ONLY_ACTIVE_ARCH=YES",
                "$workingDirectory/$sampleAppDirectory/$iOSAppDirectory"
            ) != 0
        ) {
            println("::error::iOS build Failed for configuration $podConfiguration")
            exitProcess(1)
        }
        println("::notice::Verified: SampleApp/ios for configuration $podConfiguration")
    }
    println("::endgroup::")
}

/**
 * Verify the SwiftPM SampleApp (SpmSampleApp) — React Native's experimental
 * Swift Package Manager integration (react-native >= 0.87), no CocoaPods.
 *
 * The app depends on the plugins via `file:../sdk/` links, so plain
 * `npm install` wires up the PR's working-tree plugin code — no install-local.
 * The SPM injection into the Xcode project is committed; the update command
 * only re-syncs the generated packages (codegen, autolinking, prebuilt React
 * artifacts) under `ios/build/` before the build.
 */
fun verifySpmSampleApp() {
    val appDirectory = "$workingDirectory/$spmSampleAppDirectory"
    val iosDirectory = "$appDirectory/$iOSAppDirectory"

    // Branches predating the SwiftPM sample (or repos without one) skip this
    // check instead of failing the shared iOS verification.
    if (!java.io.File(appDirectory).exists()) {
        println("::notice::$spmSampleAppDirectory not present; skipping SwiftPM verification.")
        return
    }

    println("::group::Verifying: SpmSampleApp/ios (Swift Package Manager)")
    executeCommandOrExitOnFailure("npm install", appDirectory)

    if (executeCommandOnShell(
            "node ../node_modules/react-native/scripts/setup-apple-spm.js update " +
                    "--xcodeproj SpmSampleApp.xcodeproj --yes",
            iosDirectory
        ) != 0
    ) {
        println("::error::SpmSampleApp SwiftPM sync (setup-apple-spm.js update) failed")
        exitProcess(1)
    }

    if (executeCommandOnShell(
            "xcodebuild -project SpmSampleApp.xcodeproj " +
                    "-configuration Debug " +
                    "-scheme SpmSampleApp " +
                    "-sdk iphonesimulator " +
                    "-destination \"generic/platform=iOS Simulator\" " +
                    "CODE_SIGNING_ALLOWED=NO " +
                    // arm64-only: the transitive MoEngageKMMConditionEvaluator
                    // xcframework ships no x86_64 simulator slice.
                    "ARCHS=\"arm64\" " +
                    "ONLY_ACTIVE_ARCH=YES",
            iosDirectory
        ) != 0
    ) {
        println("::error::SpmSampleApp SwiftPM build failed")
        exitProcess(1)
    }

    println("::notice::Verified: SpmSampleApp/ios (Swift Package Manager)")
    println("::endgroup::")
}

/**
 * Create the local.properties file in given directory
 */
fun createLocalPropertiesFile(directory: String) {
    executeCommandOrExitOnFailure("echo moengageAppId=\"Dummy MoEngage Key\" >> ./local.properties", directory)
}

/**
 * Returns the install-local command to install all plugins into sampleapp directory
 */
fun getInstallLocalCommand(plugins: Set<String>, excluded: Set<String> = emptySet()): String {
    var command = "install-local "
    plugins.forEach { module ->
        if (!excluded.contains(module)) {
            command += "../$module "
        }
    }
    return command
}

enum class PLATFORM {

    ANDROID_SAMPLE,

    ANDROID_EXPO,

    IOS,

    HYBRID
}
