import com.android.build.api.artifact.SingleArtifact
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "br.com.cryp.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.com.cryp"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        vectorDrawables {
            useSupportLibrary = false
        }
    }

    val localKeystoreProps = Properties().apply {
        val propsFile = rootProject.file("keystore.properties")
        if (propsFile.isFile) {
            propsFile.inputStream().use { load(it) }
        }
    }

    val releaseStorePath = providers.environmentVariable("CRYP_KEYSTORE_PATH").orNull
        ?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
    val releaseStorePassword = providers.environmentVariable("CRYP_KEYSTORE_PASSWORD").orNull
        ?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
    val releaseKeyAlias = providers.environmentVariable("CRYP_KEY_ALIAS").orNull
        ?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    val releaseKeyPassword = providers.environmentVariable("CRYP_KEY_PASSWORD").orNull
        ?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }

    val hasReleaseSigning = releaseStorePath != null &&
        releaseStorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null &&
        File(releaseStorePath).isFile

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = File(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // minSdk = 29: desabilita JAR v1 legado (Janus) e exige APK Signature Scheme v2 + v3
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
            )
        }
    }
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:crypto-jni"))
    implementation(project(":core:storage"))
    implementation(project(":core:keyboard"))
    implementation(project(":core:session"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.core.ktx)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

/**
 * Gate automatizado de seguranca (RN-12 / ADR-006) usando a API oficial SingleArtifact.MERGED_MANIFEST.
 * Inspeciona o AndroidManifest.xml mesclado final de release e falha o build diante de qualquer violacao.
 */
abstract class VerifyReleaseSecurityManifestTask : DefaultTask() {

    @get:InputFile
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val manifest = mergedManifest.get().asFile
        if (!manifest.exists()) {
            throw GradleException("[SECURITY GATE] Manifesto mesclado de release nao encontrado em: ${manifest.absolutePath}")
        }

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc = factory.newDocumentBuilder().parse(manifest)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val violations = mutableListOf<String>()

        // 1. EXATAMENTE ZERO permissoes permitidas (decisao congelada ADR-006)
        listOf("uses-permission", "uses-permission-sdk-23").forEach { tag ->
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                val name = el.getAttributeNS(androidNs, "name")
                violations += "Permissao proibida no manifesto mesclado: <$tag android:name=\"$name\"/>"
            }
        }

        // 2. Atributos obrigatorios em <application>
        val appNodes = doc.getElementsByTagName("application")
        if (appNodes.length != 1) {
            violations += "Esperado exatamente 1 <application>, encontrados ${appNodes.length}."
        } else {
            val app = appNodes.item(0) as Element
            if (app.getAttributeNS(androidNs, "allowBackup") != "false") {
                violations += "android:allowBackup deve ser explicitamente 'false'."
            }
            if (app.getAttributeNS(androidNs, "usesCleartextTraffic") != "false") {
                violations += "android:usesCleartextTraffic deve ser explicitamente 'false'."
            }
            if (app.getAttributeNS(androidNs, "debuggable") == "true") {
                violations += "android:debuggable nao pode ser 'true' em release."
            }
            if (app.getAttributeNS(androidNs, "dataExtractionRules").isNullOrBlank()) {
                violations += "android:dataExtractionRules obrigatorio."
            }
            if (app.getAttributeNS(androidNs, "fullBackupContent").isNullOrBlank()) {
                violations += "android:fullBackupContent obrigatorio."
            }
        }

        // 3. Superficie de componentes exportados e excludeFromRecents
        var mainActivityValidated = false
        listOf("activity", "activity-alias", "service", "receiver", "provider").forEach { tag ->
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                val name = el.getAttributeNS(androidNs, "name")
                val exported = el.getAttributeNS(androidNs, "exported")
                val isMainActivity = tag == "activity" && name.endsWith(".MainActivity")

                if (isMainActivity) {
                    mainActivityValidated = true
                    if (el.getAttributeNS(androidNs, "excludeFromRecents") != "true") {
                        violations += "MainActivity exige android:excludeFromRecents='true' (RN-12)."
                    }
                } else if (exported == "true") {
                    violations += "Componente nao autorizado com android:exported='true': <$tag $name>"
                }
            }
        }

        if (!mainActivityValidated) {
            violations += "MainActivity nao encontrada no manifesto mesclado."
        }

        if (violations.isNotEmpty()) {
            val report = violations.joinToString(separator = "\n  - ", prefix = "  - ")
            throw GradleException(
                "[SECURITY GATE FALHOU] Violacoes criticas no AndroidManifest.xml de release:\n$report",
            )
        }

        logger.lifecycle("[SECURITY GATE OK] Manifesto de release validado: 0 permissoes, allowBackup=false, excludeFromRecents=true.")
    }
}

androidComponents.onVariants(androidComponents.selector().withBuildType("release")) { variant ->
    val verifyTask = tasks.register<VerifyReleaseSecurityManifestTask>("verifyReleaseSecurityManifest") {
        group = "verification"
        description = "Valida manifesto mesclado de release contra a politica Zero Permissoes (RN-12 / ADR-006)."
        mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
    }

    tasks.configureEach {
        if (name == "assembleRelease" || name == "bundleRelease" || name == "check") {
            dependsOn(verifyTask)
        }
    }
}
