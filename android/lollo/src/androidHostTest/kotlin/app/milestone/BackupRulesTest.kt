package app.milestone

import java.io.File
import java.lang.reflect.Modifier
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * What leaves the phone, per channel: Google's cloud backup and the direct transfer to a
 * new phone. [goes] decides for every file and store the app keeps ([AppFileNames]), and
 * the three rule files say the same. Nothing taken from the training log goes to the
 * cloud on any Android version.
 */
class BackupRulesTest {

    private enum class Goes { ToCloudAndNewPhone, ToNewPhone, Nowhere }

    private val log = AppFileNames.EVENT_LOG

    /** The decision for each file, by its name in `filesDir`. */
    private val files = mapOf(
        log to Goes.ToNewPhone,
        // The log itself while an import is swapped in; EventLog.load puts it back.
        log + AppFileNames.BAK_SUFFIX to Goes.ToNewPhone,
        // Half-written copies.
        log + AppFileNames.TMP_SUFFIX to Goes.Nowhere,
        log + AppFileNames.IMPORT_SUFFIX to Goes.Nowhere,
        // A run is recorded on the phone it was started on.
        AppFileNames.ACTIVE_RUN to Goes.Nowhere,
        // Written again from the log at the first start.
        AppFileNames.WIDGET_SNAPSHOT to Goes.Nowhere,
        AppFileNames.WIDGET_SNAPSHOT + AppFileNames.TMP_SUFFIX to Goes.Nowhere,
    )

    /** The decision for each key-value store. */
    private val stores = mapOf(
        AppFileNames.SETTINGS_STORE to Goes.ToCloudAndNewPhone,
        AppFileNames.SETUP_STORE to Goes.ToNewPhone,
        // Answers the profile had, and the days with a planned session: the log's data.
        AppFileNames.MODALITY_STORE to Goes.ToNewPhone,
        AppFileNames.RUN_LEVEL_STORE to Goes.ToNewPhone,
        AppFileNames.REMINDER_STORE to Goes.ToNewPhone,
        // True for this phone only.
        AppFileNames.DEVICE_STORE to Goes.Nowhere,
        AppFileNames.REST_STORE to Goes.Nowhere,
        AppFileNames.TILE_STORE to Goes.Nowhere,
        AppFileNames.WIDGET_PREVIEW_STORE to Goes.Nowhere,
        AppFileNames.OSMDROID_STORE to Goes.Nowhere,
    )

    private fun paths(vararg goes: Goes): Set<Pair<String, String>> =
        files.filterValues { it in goes }.keys.map { "file" to it }.toSet() +
            stores.filterValues { it in goes }.keys.map { "sharedpref" to "$it.xml" }

    private val cloud = paths(Goes.ToCloudAndNewPhone)
    private val newPhone = paths(Goes.ToCloudAndNewPhone, Goes.ToNewPhone)

    private val android = File(REPO_ROOT, "android/lollo/src/androidMain")

    @Test
    fun everyNameTheAppKeepsHasADecision() {
        val constants = AppFileNames::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java && !it.name.endsWith("_SUFFIX") }
            .map { it.isAccessible = true; it.get(null) as String }
        assertTrue("reads the constants", log in constants)
        assertEquals(constants.toSet(), files.keys.filter { f -> f in constants }.toSet() + stores.keys)
        assertEquals("the log's temporaries", AppFileNames.LOG_SUFFIXES.map { log + it }.toSet(), files.keys.filter { it.startsWith("$log.") }.toSet())
    }

    /** A file or store opened by any other name would have no decision above. */
    @Test
    fun everyFileAndStoreIsOpenedByItsName() {
        val sources = listOf("lollo/src/commonMain", "lollo/src/androidMain", "app/src").map { File(REPO_ROOT, "android/$it") }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" } }
        val opening = Regex("""(?:keyValueStore\(|appFile\(|getSharedPreferences\(|[fF]ilesDir,)\s*([^,)]+)""")
        val names = sources.flatMap { f -> opening.findAll(f.readText()).map { f.name to it.groupValues[1].trim() } }
        assertTrue("finds the stores", names.size >= stores.size)
        // The seams themselves take the name as a parameter.
        val unnamed = names.filter { (_, name) -> !name.startsWith("AppFileNames.") && name != "name" && name != "name: String" }
        assertEquals("open files and stores by an AppFileNames constant", emptyList<Pair<String, String>>(), unnamed)
        val elsewhere = Regex("""openFileOutput\(|getDatabasePath\(|openOrCreateDatabase\(|noBackupFilesDir|getExternalFilesDir\(|preferencesDataStore|getDir\(""")
        assertEquals("files outside filesDir", emptyList<String>(), sources.filter { elsewhere.containsMatchIn(it.readText()) }.map { it.name })
    }

    @Test
    fun android12AndLaterSplitTheCloudFromANewPhone() {
        val rules = xml("res/xml/data_extraction_rules.xml")
        val sections = children(rules).associateBy { it.tagName }
        assertEquals("a missing section would copy everything", setOf("cloud-backup", "device-transfer"), sections.keys)
        assertEquals("cloud", cloud, includes(sections.getValue("cloud-backup")).keys)
        assertEquals("new phone", newPhone, includes(sections.getValue("device-transfer")).keys)
    }

    @Test
    fun android9To11SplitThemWithTheTransferFlag() {
        val rules = includes(xml("res/xml-v28/backup_rules.xml"))
        assertEquals("new phone", newPhone, rules.keys)
        assertEquals("cloud", cloud, rules.filterValues { it == "" }.keys)
        assertEquals(setOf("", "deviceToDeviceTransfer"), rules.values.toSet())
    }

    /** Android 8.1 and earlier cannot tell the two apart, and refuse a third attribute. */
    @Test
    fun olderAndroidGetsTheCloudRulesAlone() {
        val rules = xml("res/xml/backup_rules.xml")
        assertEquals(cloud, includes(rules).keys)
        assertTrue(children(rules).all { it.attributes.length == 2 })
    }

    @Test
    fun theManifestNamesTheRules() {
        val app = children(xml("AndroidManifest.xml")).single { it.tagName == "application" }
        assertEquals("@xml/data_extraction_rules", app.getAttribute("android:dataExtractionRules"))
        assertEquals("@xml/backup_rules", app.getAttribute("android:fullBackupContent"))
    }

    /** The (domain, path) of each `include` under [e], with its `requireFlags`. Only
     *  includes: with one present, Android copies nothing the rules do not name. */
    private fun includes(e: Element): Map<Pair<String, String>, String> {
        val kids = children(e)
        assertTrue("${e.tagName}: includes only", kids.isNotEmpty() && kids.all { it.tagName == "include" })
        return kids.associate { (it.getAttribute("domain") to it.getAttribute("path")) to it.getAttribute("requireFlags") }
    }

    private fun xml(path: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(android, path)).documentElement

    private fun children(e: Element): List<Element> =
        (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }
}
