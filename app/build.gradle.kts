import jdk.internal.net.http.common.Log.channel
import org.jetbrains.kotlin.konan.properties.hasProperty
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

plugins {
    alias(libs.plugins.android.application)
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
}

fun readLocalOrEnvString(key: String, defaultValue: String = ""): String {
    val props = Properties().apply {
        File("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    return System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: props.getProperty(key, defaultValue).trim()
}

fun readLocalOrEnvInt(key: String, defaultValue: Int): Int {
    return readLocalOrEnvString(key).toIntOrNull() ?: defaultValue
}

android {
    namespace = "site.bhavishya.agent"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    signingConfigs {
        create("release") {
            val props = Properties().apply {
                rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
            }
            fun readSigningValue(key: String): String {
                return System.getenv(key)?.takeIf { it.isNotBlank() }
                    ?: props.getProperty(key, "").trim()
            }
            val keystorePath = readSigningValue("KEYSTORE_FILE")
            if (keystorePath.isNotEmpty()) {
                storeFile = file(keystorePath)
                storePassword = readSigningValue("KEYSTORE_PASSWORD")
                keyAlias = readSigningValue("KEY_ALIAS")
                keyPassword = readSigningValue("KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "site.bhavishya.agent"
        minSdk = 28
        targetSdk = 36
        versionCode = readLocalOrEnvInt("BHAVISHYA_VERSION_CODE", 30)
        versionName = readLocalOrEnvString("BHAVISHYA_VERSION_NAME", "0.8.0")
        buildConfigField("String", "VERSION_INFO", getVersionGit())
        buildConfigField("String", "APP_ORIGIN", "\"Bhavishya | bhavishya.site\"")
        val voiceProperties = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        val chirpKey = System.getenv("CHIRP_TTS_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
            ?: voiceProperties.getProperty("CHIRP_TTS_API_KEY", "").trim()
        require(chirpKey.all { it.isLetterOrDigit() || it == '_' || it == '-' }) { "Invalid CHIRP_TTS_API_KEY format" }
        // APK wrapping prevents plaintext storage, not extraction: the unwrap key ships too.
        val (chirpPayload, chirpWrapKey) = if (chirpKey.isNotEmpty()) {
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
            Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(chirpKey.toByteArray(Charsets.UTF_8))) to
                Base64.getEncoder().encodeToString(key.encoded)
        } else {
            voiceProperties.getProperty("CHIRP_TTS_KEY_PAYLOAD", "").trim() to
                voiceProperties.getProperty("CHIRP_TTS_KEY_WRAP", "").trim()
        }
        require(chirpPayload.isEmpty() == chirpWrapKey.isEmpty()) { "Incomplete encrypted Chirp key configuration" }
        if (chirpPayload.isNotEmpty()) {
            val valid = try {
                val payload = Base64.getDecoder().decode(chirpPayload)
                val wrap = Base64.getDecoder().decode(chirpWrapKey)
                require(payload.size > 28 && wrap.size == 32)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(wrap, "AES"), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
                }
                val plain = cipher.doFinal(payload.copyOfRange(12, payload.size)).toString(Charsets.UTF_8)
                plain.isNotBlank() && plain.all { it.isLetterOrDigit() || it == '_' || it == '-' }
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: java.security.GeneralSecurityException) {
                false
            }
            require(valid) { "Invalid encrypted Chirp key configuration; provision it again" }
        }
        buildConfigField("String", "CHIRP_TTS_KEY_PAYLOAD", "\"$chirpPayload\"")
        buildConfigField("String", "CHIRP_TTS_KEY_WRAP", "\"$chirpWrapKey\"")
        buildConfigField("String", "BUILD_FINGERPRINT", "\"${getBuildFingerprint()}\"")
        // Plans are bought on bhavishya.site (Razorpay). The Play app must not sell or point to outside payment,
        // so it only shows the current plan. true = Google Play Billing inside the app (code kept, off).
        buildConfigField("boolean", "IN_APP_PURCHASES", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }


    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            isShrinkResources = false
            buildConfigField("String", "AUTH_BASE_URL", "\"http://127.0.0.1:3000\"")
            buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"1047696225901-sujo59rj92o47q69o6fsvpiuc08785d3.apps.googleusercontent.com\"")
            buildConfigField("String", "RAZORPAY_KEY", "\"rzp_test_U3VNjVs3TkZ77z\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }

        // Debug build (debug signing, logs, /debug tools) that talks to the LIVE backend.
        // Same package as debug, so installing one replaces the other.
        create("live") {
            initWith(getByName("debug"))
            buildConfigField("String", "AUTH_BASE_URL", "\"https://65-2-231-144.sslip.io\"")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
        }

        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            buildConfigField("String", "AUTH_BASE_URL", "\"https://65-2-231-144.sslip.io\"")
            buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"1047696225901-sujo59rj92o47q69o6fsvpiuc08785d3.apps.googleusercontent.com\"")
            buildConfigField("String", "RAZORPAY_KEY", "\"rzp_test_U3VNjVs3TkZ77z\"")
            isShrinkResources = true
            buildConfigField("String", "AUTH_BASE_URL", "\"https://65-2-231-144.sslip.io\"")
            buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"1047696225901-sujo59rj92o47q69o6fsvpiuc08785d3.apps.googleusercontent.com\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }

    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
        viewBinding = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.constraintlayout)
    implementation(libs.gson)

    implementation(libs.oapi.sdk)
    implementation(libs.dingtalk)


    // LangChain4j (exclude JDK http-client, use OkHttp adapter for Android)
    implementation(libs.langchain4j.core)
    implementation(libs.langchain4j.openai) {
        exclude(group = "dev.langchain4j", module = "langchain4j-http-client-jdk")
    }
    implementation(libs.okhttp)
    implementation("com.google.api.grpc:grpc-google-cloud-texttospeech-v1:2.105.0")
    implementation("io.grpc:grpc-okhttp:1.85.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.utilcode)
    implementation(libs.ok2curl)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.mmkv)
    implementation(libs.adapter)
    implementation(libs.glide)
    implementation(libs.glide.transformations)
    implementation(libs.easyfloat)


    // Jetpack Compose
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    // Q149: picking a whole folder with 📎.
    implementation("androidx.documentfile:documentfile:1.0.1")
    // Q171: in-app camera for take_photo
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")


    // ZXing 二维码/条形码扫描
    implementation(libs.zxing)

    // NanoHTTPD 嵌入式 HTTP 服务器（局域网配置服务）
    implementation(libs.nanohttpd)

    // Google Sign-In (Credential Manager)
    // Google Play Billing (paid plans). Play requires Billing Library 8+ for new apps and updates.
    implementation("com.android.billingclient:billing-ktx:8.3.0")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")


    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

tasks.register("injectBuildFingerprint") {
    doLast {
        val gitHash = try {
            val p = Runtime.getRuntime().exec("git rev-parse HEAD")
            val r = BufferedReader(InputStreamReader(p.inputStream))
            r.readLine()?.trim() ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val ts = System.currentTimeMillis()
        val builder = System.getenv("BUILDER_ID") ?: System.getProperty("user.name") ?: "local"
        val fp = "t=$ts\nc=$gitHash\nb=$builder\nv=${android.defaultConfig.versionName}"
        val hexEncoded = fp.toByteArray().joinToString("") { "%02x".format(it) }
        file("src/main/assets/.pcfp").apply {
            parentFile.mkdirs()
            writeText(hexEncoded)
        }
    }
}
val legalAssetsDirectory = layout.buildDirectory.dir("generated/legalAssets")
val prepareLegalNotices by tasks.registering(Sync::class) {
    from(rootProject.file("LICENSE"), rootProject.file("NOTICE"))
    into(legalAssetsDirectory.map { it.dir("legal") })
}
android.sourceSets.getByName("main").assets.directories.add(legalAssetsDirectory.get().asFile.absolutePath)
tasks.named("preBuild") { dependsOn("injectBuildFingerprint", prepareLegalNotices) }

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                val versionName = android.defaultConfig.versionName ?: "0.0.0"
                val fileName = "Bhavishya_v${versionName}_${variant.name}_${getDateTime()}.apk"
                println("output file name: $fileName")
                output.outputFileName.set(fileName)
            }
        }
    }
}

fun getVersionGit(): String {
    val process1 = Runtime.getRuntime().exec("git rev-parse --abbrev-ref HEAD")
    val reader1 = BufferedReader(InputStreamReader(process1.inputStream))
    val branch = reader1.readLine()?.trim()
    reader1.close()

    val process2 = Runtime.getRuntime().exec("git rev-parse HEAD")
    val reader2 = BufferedReader(InputStreamReader(process2.inputStream))
    val sha1 = reader2.readLine()?.trim()
    reader2.close()
    // 将数据拼接起来，如果只需要SHA-1 那么就可以不执行process1命令
    return "\"" + branch + "_" + sha1 + "\""
}

fun getBuildFingerprint(): String {
    val gitHash = try {
        val p = Runtime.getRuntime().exec("git rev-parse --short HEAD")
        val r = BufferedReader(InputStreamReader(p.inputStream))
        r.readLine()?.trim() ?: "unknown"
    } catch (_: Exception) { "unknown" }
    val ts = SimpleDateFormat("yyyyMMdd_HHmmss").format(Date())
    val builder = System.getenv("BUILDER_ID") ?: System.getProperty("user.name") ?: "local"
    return "$gitHash|$ts|$builder"
}

fun getDateTime(): String {
    val df = SimpleDateFormat("yyyyMMdd_HHmmss");
    return df.format(Date());
}

fun getParameter(key: String, defaultValue: String): String {
    var value = defaultValue
    val hasProperty = project.hasProperty(key)
    if (hasProperty) {
        val property = project.properties[key] as String?
        if (!property.isNullOrEmpty()) {
            value = property
            println("get property[$key]from project:$value")
            return value
        }
    }
    val localPropertiesFile = project.rootProject.file("local.properties")
    val localProperties = Properties()
    if (localPropertiesFile.exists()) {
        localProperties.load(localPropertiesFile.inputStream())
        val hasLocalProperty = localProperties.hasProperty(key)
        if (hasLocalProperty) {
            val property = localProperties[key] as String?
            if (!property.isNullOrEmpty()) {
                value = property
                println("get property[$key]from local:$value")
                return value
            }
        }
    }
    println("get property[$key] from default:$value")
    return value
}
