plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.parcelize) apply false
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.binary.compatibility.validator)
}

apiValidation {
    ignoredProjects.add("example")
    nonPublicMarkers.add("androidx.annotation.RestrictTo")
}

// The contract vectors live in test-vectors/test-vectors.json and are added to every module's test
// resources. This guards against a module growing its own diverging copy again.
tasks.register("checkTestVectors") {
    val shared = layout.projectDirectory.file("test-vectors/test-vectors.json")
    val strays = listOf("core", "paymentelement", "paymentsheet", "googlepay")
        .map { layout.projectDirectory.file("$it/src/test/resources/test-vectors.json") }
    inputs.files(shared)
    doLast {
        if (!shared.asFile.isFile) throw GradleException("Missing shared ${shared.asFile}")
        strays.filter { it.asFile.exists() }.forEach {
            throw GradleException("Remove ${it.asFile}: test-vectors.json is shared from test-vectors/")
        }
    }
}

subprojects {
    tasks.matching { it.name == "test" || it.name.startsWith("testDebug") }.configureEach {
        dependsOn(rootProject.tasks.named("checkTestVectors"))
    }
}
