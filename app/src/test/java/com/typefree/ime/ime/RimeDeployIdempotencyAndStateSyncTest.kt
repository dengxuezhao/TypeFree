package com.typefree.ime.ime

import com.typefree.ime.data.DoublePinyinLayout
import com.typefree.ime.data.InputScheme
import com.typefree.ime.ime.engine.RimeDataManager
import com.typefree.ime.ime.engine.RimeDeploymentState
import com.typefree.rime.RimeBridge
import com.typefree.rime.RimeContextSnapshot
import com.typefree.rime.RimeSessionClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RimeDeployIdempotencyAndStateSyncTest {

    private class TrackingStubRimeClient(
        override val isNativeLoaded: Boolean = false
    ) : RimeSessionClient {
        override var isDeployed: Boolean = false
        override var activeSchemaId: String = "rime_ice"
            private set
        override var wordCount: Int = 26_000
        override var pageSize: Int = 9

        var deployCalls: Int = 0
        var selectCalls: Int = 0
        val deployedHistory = mutableListOf<String>()
        val selectedHistory = mutableListOf<String>()

        override fun initialize(sharedDataDir: String, userDataDir: String): Boolean = true

        override fun deploy(primarySchemaId: String): Boolean {
            deployCalls++
            if (primarySchemaId.isNotBlank()) {
                activeSchemaId = primarySchemaId
                deployedHistory.add(primarySchemaId)
            }
            isDeployed = true
            return true
        }

        override fun selectSchema(schemaId: String): Boolean {
            selectCalls++
            activeSchemaId = schemaId
            selectedHistory.add(schemaId)
            isDeployed = true
            return true
        }

        override fun processKey(keyCode: Int, mask: Int): Boolean = false
        override fun processKeyText(keys: String): RimeContextSnapshot = RimeContextSnapshot()
        override fun getContext(maxCandidates: Int): RimeContextSnapshot = RimeContextSnapshot()
        override fun selectCandidate(index: Int): String? = null
        override fun commitComposition(): String? = null
        override fun getCommit(): String? = null
        override fun clearComposition() {}
        override fun setOption(option: String, value: Boolean) {}
        override fun getOption(option: String): Boolean = false
        override fun syncUserData(): Boolean = true
        override fun getVersion(): String = "1.17.0-stub"
    }

    private fun resolveMainRimeAssetsDir(): File? {
        return listOf(
            File("src/main/assets/rime"),
            File("app/src/main/assets/rime")
        ).firstOrNull { File(it, "default.yaml").exists() }
    }

    private fun loadNativeBridgeOrSkip(): RimeBridge? {
        val nativeDylibPresent = listOf(
            File("rime/build/host-macos/librime_jni.dylib"),
            File("../rime/build/host-macos/librime_jni.dylib")
        ).any { it.isFile }
        val bridge = RimeBridge()
        if (!bridge.isNativeLoaded) {
            if (nativeDylibPresent) {
                throw AssertionError("Host librime_jni.dylib exists but failed to load in RimeBridge")
            }
            return null
        }
        return bridge
    }

    private fun createMinimalCustomZip(schemaId: String, displayName: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("$schemaId.schema.yaml"))
            zos.write(
                """
                schema:
                  schema_id: $schemaId
                  name: $displayName
                  version: "1.0"
                engine:
                  processors:
                    - speller
                    - selector
                  segmentors:
                    - abc_segmentor
                  translators:
                    - table_translator
                speller:
                  alphabet: abcdefghijklmnopqrstuvwxyz
                translator:
                  dictionary: $schemaId
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("$schemaId.dict.yaml"))
            zos.write(
                """
                ---
                name: $schemaId
                version: "1.0"
                sort: by_weight
                ...
                测	ce	100
                试	si	100
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun `Cold start deployDefaultSync is idempotent and uses fast selectSchema on real native librime`() {
        val mainDir = resolveMainRimeAssetsDir() ?: return
        val bridge = loadNativeBridgeOrSkip() ?: return

        val tempRoot = Files.createTempDirectory("rime_cold_start_idempotent_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            mainDir.copyRecursively(sharedDir, overwrite = true)

            val firstDm = RimeDataManager(sharedDir, userDir, bridge)
            val firstState = firstDm.deployDefaultSync(InputScheme.RIME_PINYIN)
            assertTrue("First deploy must succeed: $firstState", firstState is RimeDeploymentState.Ready)

            val dictYaml = File(sharedDir, "rime_ice.dict.yaml")
            val defaultCustom = File(sharedDir, "default.custom.yaml")
            val builtDefault = File(userDir, "build/default.yaml")
            val builtTable = File(userDir, "build/rime_ice.table.bin")
            assertTrue(dictYaml.isFile)
            assertTrue(defaultCustom.isFile)
            assertTrue(builtDefault.isFile)
            assertTrue(builtTable.isFile)

            // Backdate sources (-10s) and compiled artifacts (-5s) preserving real-world order
            // (compiled newer than sources), so any accidental rewrite or rebuild changes mtime unambiguously.
            val sourceOldTime = System.currentTimeMillis() - 10_000L
            val buildOldTime = sourceOldTime + 5_000L
            sharedDir.walkTopDown().filter { it.isFile }.forEach { it.setLastModified(sourceOldTime) }
            File(userDir, "build").walkTopDown().filter { it.isFile }.forEach { it.setLastModified(buildOldTime) }
            val dictMtimeBefore = dictYaml.lastModified()
            val defaultCustomMtimeBefore = defaultCustom.lastModified()
            val builtDefaultMtimeBefore = builtDefault.lastModified()
            val builtTableMtimeBefore = builtTable.lastModified()

            // Simulate a fresh cold start on the same directories
            val secondBridge = RimeBridge()
            assertTrue(secondBridge.isNativeLoaded)
            val secondDm = RimeDataManager(sharedDir, userDir, secondBridge)
            val secondState = secondDm.deployDefaultSync(InputScheme.RIME_PINYIN)
            assertTrue("Cold-start fast path must reach Ready: $secondState", secondState is RimeDeploymentState.Ready)
            val ready = secondState as RimeDeploymentState.Ready
            assertEquals("rime_ice", ready.activeSchemaId)
            assertTrue("wordCount must be populated on fast selectSchema path", ready.wordCount > 0)

            assertEquals("rime_ice.dict.yaml must not be rewritten on cold start", dictMtimeBefore, dictYaml.lastModified())
            assertEquals("default.custom.yaml must not be rewritten on cold start", defaultCustomMtimeBefore, defaultCustom.lastModified())
            assertEquals("build/default.yaml must not be deleted/rebuilt on cold start", builtDefaultMtimeBefore, builtDefault.lastModified())
            assertEquals("build/rime_ice.table.bin must not be rebuilt on cold start", builtTableMtimeBefore, builtTable.lastModified())

            // Verify actual librime decoding works after fast-select cold start
            val snap = secondBridge.processKeyText("nihao")
            val candidateTexts = snap.candidates.map { it.text }
            assertTrue("Expected 你好 in candidates after fast-select cold start, got $candidateTexts", candidateTexts.contains("你好"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Alternative deploy paths and syncDeploymentStateIfOperational clear Idle state`() {
        val tempRoot = Files.createTempDirectory("rime_state_sync_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            File(sharedDir, "default.yaml").writeText("schema_list:\n  - schema: rime_ice\n")
            File(sharedDir, "double_pinyin.schema.yaml").writeText("schema:\n  schema_id: double_pinyin\n  name: 自然码\n")

            val stub = TrackingStubRimeClient()
            val dm = RimeDataManager(sharedDir, userDir, stub)
            assertTrue(dm.deploymentState.value is RimeDeploymentState.Idle)

            // ensureBuiltInSchemaDeployedSync must promote Idle -> Ready
            assertTrue(dm.ensureBuiltInSchemaDeployedSync("double_pinyin"))
            val afterEnsure = dm.deploymentState.value
            assertTrue("ensureBuiltInSchemaDeployedSync must leave Ready state, got $afterEnsure", afterEnsure is RimeDeploymentState.Ready)
            assertEquals("double_pinyin", (afterEnsure as RimeDeploymentState.Ready).activeSchemaId)

            // Fresh manager sharing an already-deployed bridge must reconcile via syncDeploymentStateIfOperational()
            val dm2 = RimeDataManager(sharedDir, userDir, stub)
            assertTrue(dm2.deploymentState.value is RimeDeploymentState.Idle)
            dm2.syncDeploymentStateIfOperational()
            val afterSync = dm2.deploymentState.value
            assertTrue("syncDeploymentStateIfOperational must reconcile Idle -> Ready, got $afterSync", afterSync is RimeDeploymentState.Ready)
            assertEquals("double_pinyin", (afterSync as RimeDeploymentState.Ready).activeSchemaId)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Custom schema import and reload preserve ext, tencent, and grammar model flags in Ready state`() {
        val tempRoot = Files.createTempDirectory("rime_ready_flags_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            File(sharedDir, "default.yaml").writeText("schema_list:\n  - schema: rime_ice\n")
            val cnDicts = File(sharedDir, "cn_dicts").apply { mkdirs() }
            File(cnDicts, "base.dict.yaml").writeBytes(ByteArray(2_100_000) { 'a'.code.toByte() })
            File(cnDicts, "ext.dict.yaml").writeBytes(ByteArray(600_000) { 'b'.code.toByte() })
            File(cnDicts, "tencent.dict.yaml").writeBytes(ByteArray(1_100_000) { 'c'.code.toByte() })
            File(sharedDir, "wanxiang-lts-zh-hans.gram").writeBytes(ByteArray(64) { 1 })

            val stub = TrackingStubRimeClient()
            val dm = RimeDataManager(sharedDir, userDir, stub)

            val zipBytes = createMinimalCustomZip("demo_table", "演示码表")
            dm.importEnhancedSchemaPackageSync(ByteArrayInputStream(zipBytes))
            val afterImport = dm.deploymentState.value as? RimeDeploymentState.Ready
            assertTrue("importEnhancedSchemaPackageSync must emit Ready", afterImport != null)
            assertTrue("hasFullRimeIce must be preserved", afterImport!!.hasFullRimeIce)
            assertTrue("hasExtRimeIce must be preserved", afterImport.hasExtRimeIce)
            assertTrue("hasTencentRimeIce must be preserved", afterImport.hasTencentRimeIce)
            assertEquals("wanxiang-lts-zh-hans", afterImport.activeGrammarModelId)

            val afterReload = dm.reloadActiveEnhancedSchemaSync("demo_table") as? RimeDeploymentState.Ready
            assertTrue("reloadActiveEnhancedSchemaSync must emit Ready", afterReload != null)
            assertTrue("hasExtRimeIce must be preserved after reload", afterReload!!.hasExtRimeIce)
            assertTrue("hasTencentRimeIce must be preserved after reload", afterReload.hasTencentRimeIce)
            assertEquals("wanxiang-lts-zh-hans", afterReload.activeGrammarModelId)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Pinyin dict import, removal, and restore preserve selected DoublePinyinLayout`() = runBlocking {
        val tempRoot = Files.createTempDirectory("rime_shuangpin_preserve_").toFile()
        try {
            val sharedDir = File(tempRoot, "shared").apply { mkdirs() }
            val userDir = File(tempRoot, "user").apply { mkdirs() }
            File(sharedDir, "default.yaml").writeText("schema_list:\n  - schema: rime_ice\n")
            File(sharedDir, "cn_dicts").mkdirs()

            val stub = TrackingStubRimeClient()
            val dm = RimeDataManager(sharedDir, userDir, stub)

            val sampleTsv = "自然码词条\tzi ran ma ci tiao\t1000\n"
            val (stem, importedState) = dm.importPinyinUserDict(
                sourceFileName = "my_zrm.tsv",
                inputStream = ByteArrayInputStream(sampleTsv.toByteArray(StandardCharsets.UTF_8)),
                currentScheme = InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                doublePinyinLayout = DoublePinyinLayout.NATURAL
            )
            assertEquals("my_zrm", stem)
            assertTrue(importedState is RimeDeploymentState.Ready)
            assertEquals("double_pinyin", (importedState as RimeDeploymentState.Ready).activeSchemaId)

            val removedState = dm.removePinyinUserDict(
                stem = stem,
                currentScheme = InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                doublePinyinLayout = DoublePinyinLayout.NATURAL
            )
            assertTrue(removedState is RimeDeploymentState.Ready)
            assertEquals("double_pinyin", (removedState as RimeDeploymentState.Ready).activeSchemaId)

            val restoredState = dm.restoreDefaultRimeDataSync(
                scheme = InputScheme.RIME_DOUBLE_PINYIN_FLYPY,
                doublePinyinLayout = DoublePinyinLayout.NATURAL
            )
            assertTrue(restoredState is RimeDeploymentState.Ready)
            assertEquals("double_pinyin", (restoredState as RimeDeploymentState.Ready).activeSchemaId)
            assertFalse(
                "Must never revert Natural double-pinyin layout back to double_pinyin_flypy",
                stub.deployedHistory.contains("double_pinyin_flypy")
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ComposeInputMethodService prevents zombie Recomposer and paused frame clock`() {
        val candidates = listOf(
            File("src/main/java/com/typefree/ime/ime/ComposeInputMethodService.kt"),
            File("app/src/main/java/com/typefree/ime/ime/ComposeInputMethodService.kt")
        )
        val composeImsSrc = candidates.first { it.isFile }.readText()
        assertTrue(
            "ComposeView must align disposal with WindowRecomposer detach cancellation",
            composeImsSrc.contains("ViewCompositionStrategy.DisposeOnDetachedFromWindow")
        )
        assertFalse(
            "ComposeView must not use DisposeOnViewTreeLifecycleDestroyed",
            composeImsSrc.contains("ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed")
        )
        assertTrue(
            "ComposeInputMethodService must inspect and recover cancelled WindowRecomposers",
            composeImsSrc.contains("ensureComposeRecomposerHealthy(") &&
                composeImsSrc.contains("Recomposer.State.ShuttingDown") &&
                composeImsSrc.contains("clearDeadWindowRecomposerLinks(")
        )
        assertTrue(
            "IME host container must self-heal lifecycle and recomposer on window visibility and touch",
            composeImsSrc.contains("override fun onWindowVisibilityChanged(visibility: Int)") &&
                composeImsSrc.contains("override fun dispatchTouchEvent(ev: MotionEvent?): Boolean")
        )
        val onWindowHiddenBody = composeImsSrc
            .substringAfter("override fun onWindowHidden() {")
            .substringBefore("override fun onDestroy()")
            .lineSequence()
            .filterNot { it.trim().startsWith("//") }
            .joinToString("\n")
        assertFalse(
            "onWindowHidden must NOT emit ON_STOP / downgrade to CREATED",
            onWindowHiddenBody.contains("Lifecycle.Event.ON_STOP") ||
                onWindowHiddenBody.contains("Lifecycle.State.CREATED")
        )
    }
}
