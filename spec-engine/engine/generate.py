#!/usr/bin/env python3
"""AppForge generator: AppSpec JSON -> complete Android project from templates.

Supported template family (v1): one entity with a list screen (search +
create) and a form screen (create/edit/delete) backed by Room — the notes
pattern. Specs outside this family are rejected with a clear error rather
than generating broken code. All user-visible strings, colors, package id,
entity/field names come from the spec; code structure comes only from the
templates below. No secrets are written into the generated project: release
signing is read from environment variables at build time.
"""
import json
import shutil
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from validate import validate_spec  # noqa: E402

# Pinned versions — must match gradle/libs.versions.toml (stage 2).
VERSIONS = {
    "agp": "9.4.1",
    "kotlin": "2.5.0",
    "ksp": "2.3.15",
    "composeBom": "2026.12.00",
    "activityCompose": "1.13.0",
    "lifecycle": "2.11.1",
    "room": "2.8.5",
    "coroutines": "1.11.0",
    "compileSdk": 37,
    "targetSdk": 37,
    "minSdk": 26,
    "gradle": "9.6.0",
}


class UnsupportedSpec(Exception):
    pass


def _check_supported(spec):
    entities = spec["data"]["entities"]
    if len(entities) != 1:
        raise UnsupportedSpec(
            f"قالب v1 يدعم كيانًا واحدًا، المواصفة فيها {len(entities)}"
        )
    entity = entities[0]
    types = {s["type"] for s in spec["screens"]}
    if not {"list", "form"} <= types:
        raise UnsupportedSpec("قالب v1 يتطلب شاشة list وشاشة form")
    string_fields = [f for f in entity["fields"] if f["type"] == "string"]
    if len(string_fields) < 1:
        raise UnsupportedSpec("قالب v1 يتطلب حقلًا نصيًا واحدًا على الأقل")
    return entity, string_fields


def _kt_string(value):
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def _color_argb(hex_color):
    return "0xFF" + hex_color[1:].upper()


def render_files(spec):
    """Return {relative_path: content} for the generated project."""
    entity, string_fields = _check_supported(spec)
    app = spec["app"]
    pkg = app["packageId"]
    pkg_path = pkg.replace(".", "/")
    entity_name = entity["name"]
    title_field = string_fields[0]
    body_field = string_fields[1] if len(string_fields) > 1 else None
    list_screen = next(s for s in spec["screens"] if s["type"] == "list")
    form_screen = next(s for s in spec["screens"] if s["type"] == "form")
    labels = {c["id"]: c["label"] for s in spec["screens"] for c in s["components"]}
    search_label = next(
        (c["label"] for c in list_screen["components"] if c["type"] == "searchField"),
        "بحث",
    )
    add_label = next(
        (c["label"] for c in list_screen["components"] if c["type"] == "fab"), "جديد"
    )
    save_label = next(
        (c["label"] for c in form_screen["components"]
         if c.get("action", {}).get("type") == "save"), "حفظ",
    )
    delete_label = next(
        (c["label"] for c in form_screen["components"]
         if c.get("action", {}).get("type") == "delete"), "حذف",
    )
    field_labels = {
        c["field"]: c["label"] for c in form_screen["components"] if c.get("field")
    }
    permissions_xml = "\n".join(
        f'    <uses-permission android:name="{p}" />' for p in spec["permissions"]
    )
    direction = "Rtl" if app["direction"] == "rtl" else "Ltr"
    v = VERSIONS

    files = {}
    files["settings.gradle.kts"] = f"""pluginManagement {{
    repositories {{
        google()
        mavenCentral()
        gradlePluginPortal()
    }}
}}
dependencyResolutionManagement {{
    repositories {{
        google()
        mavenCentral()
    }}
}}
rootProject.name = "generated-app"
include(":app")
"""
    files["build.gradle.kts"] = f"""plugins {{
    id("com.android.application") version "{v['agp']}" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "{v['kotlin']}" apply false
    id("com.google.devtools.ksp") version "{v['ksp']}" apply false
}}
"""
    files["gradle.properties"] = """org.gradle.jvmargs=-Xmx640m -Dfile.encoding=UTF-8
org.gradle.parallel=false
org.gradle.workers.max=1
kotlin.compiler.execution.strategy=in-process
android.useAndroidX=true
"""
    files["gradle/wrapper/gradle-wrapper.properties"] = f"""distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionUrl=https\\://services.gradle.org/distributions/gradle-{v['gradle']}-bin.zip
networkTimeout=10000
validateDistributionUrl=true
zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists
"""
    files["app/build.gradle.kts"] = f"""plugins {{
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}}

// Release signing comes only from the environment (CI secrets / local env).
// No keystore path or password is ever written into this project.
val keystorePath = System.getenv("APPFORGE_KEYSTORE_PATH")
val keystorePassword = System.getenv("APPFORGE_KEYSTORE_PASSWORD")
val keyAlias = System.getenv("APPFORGE_KEY_ALIAS")
val keyPassword = System.getenv("APPFORGE_KEY_PASSWORD")

android {{
    namespace = "{pkg}"
    compileSdk {{
        version = release({v['compileSdk']}) {{
            minorApiLevel = 1
        }}
    }}

    defaultConfig {{
        applicationId = "{pkg}"
        minSdk = {v['minSdk']}
        targetSdk = {v['targetSdk']}
        versionCode = {app['versionCode']}
        versionName = "{app['versionName']}"
    }}

    signingConfigs {{
        if (!keystorePath.isNullOrBlank()) {{
            create("release") {{
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }}
        }}
    }}

    buildTypes {{
        release {{
            isMinifyEnabled = false
            if (!keystorePath.isNullOrBlank()) {{
                signingConfig = signingConfigs.getByName("release")
            }}
        }}
    }}

    compileOptions {{
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }}

    buildFeatures {{
        compose = true
    }}

    lint {{
        abortOnError = true
        checkReleaseBuilds = false
    }}
}}

dependencies {{
    val composeBom = platform("androidx.compose:compose-bom:{v['composeBom']}")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:{v['activityCompose']}")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:{v['lifecycle']}")
    implementation("androidx.room:room-runtime:{v['room']}")
    implementation("androidx.room:room-ktx:{v['room']}")
    ksp("androidx.room:room-compiler:{v['room']}")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:{v['coroutines']}")
    testImplementation("junit:junit:4.13.2")
}}
"""
    files["app/src/main/AndroidManifest.xml"] = f"""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
{permissions_xml}
    <application
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@android:style/Theme.Material.NoActionBar">
        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
"""
    files["app/src/main/res/values/strings.xml"] = f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">{app['name']}</string>
</resources>
"""
    files["local.properties.example"] = "# انسخ إلى local.properties وضع مسار SDK\n# sdk.dir=/path/to/android-sdk\n"

    body_prop = ""
    if body_field:
        body_prop = f"""
    val {body_field['name']}: String = "","""
    searchable = [f for f in string_fields if f["searchable"]] or string_fields
    search_where = " OR ".join(f"{f['name']} LIKE '%' || :query || '%'" for f in searchable)
    table = entity_name.lower() + "s"

    files[f"app/src/main/java/{pkg_path}/Data.kt"] = f"""package {pkg}

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "{table}")
data class {entity_name}(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val {title_field['name']}: String,{body_prop}
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface {entity_name}Dao {{
    @Query("SELECT * FROM {table} ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<{entity_name}>>

    @Query("SELECT * FROM {table} WHERE {search_where} ORDER BY updatedAt DESC")
    fun search(query: String): Flow<List<{entity_name}>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: {entity_name}): Long

    @Update
    suspend fun update(item: {entity_name})

    @Delete
    suspend fun delete(item: {entity_name})
}}

@Database(entities = [{entity_name}::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {{
    abstract fun dao(): {entity_name}Dao
}}
"""
    body_state = ""
    body_param = ""
    body_assign = ""
    if body_field:
        bn = body_field["name"]
        body_state = f"""
    var {bn} by mutableStateOf("")
        private set"""
        body_param = f", {bn}: String"
        body_assign = f"\n                {bn} = {bn},"
    files[f"app/src/main/java/{pkg_path}/MainViewModel.kt"] = f"""package {pkg}

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {{
    private val dao = Room.databaseBuilder(
        application, AppDatabase::class.java, "app.db"
    ).build().dao()

    val query = MutableStateFlow("")

    @OptIn(ExperimentalCoroutinesApi::class)
    val items: Flow<List<{entity_name}>> = query.flatMapLatest {{ q ->
        if (q.isBlank()) dao.observeAll() else dao.search(q.trim())
    }}

    var editing by mutableStateOf<{entity_name}?>(null)
        private set
    var {title_field['name']} by mutableStateOf("")
        private set{body_state}

    fun onQueryChange(value: String) {{ query.value = value }}
    fun on{title_field['name'].capitalize()}Change(value: String) {{ {title_field['name']} = value }}
{"" if not body_field else f"    fun on{body_field['name'].capitalize()}Change(value: String) {{ {body_field['name']} = value }}"}
    fun startCreate() {{
        editing = {entity_name}({title_field['name']} = "")
        {title_field['name']} = ""
{"" if not body_field else f"        {body_field['name']} = \"\""}
    }}

    fun startEdit(item: {entity_name}) {{
        editing = item
        {title_field['name']} = item.{title_field['name']}
{"" if not body_field else f"        {body_field['name']} = item.{body_field['name']}"}
    }}

    fun cancelEdit() {{ editing = null }}

    fun save() {{
        val current = editing ?: return
        if ({title_field['name']}.isBlank()) return
        viewModelScope.launch {{
            val item = current.copy(
                {title_field['name']} = {title_field['name']}.trim(),{body_assign}
                updatedAt = System.currentTimeMillis(),
            )
            if (item.id == 0L) dao.insert(item) else dao.update(item)
            editing = null
        }}
    }}

    fun delete(item: {entity_name}) {{
        viewModelScope.launch {{
            dao.delete(item)
            if (editing?.id == item.id) editing = null
        }}
    }}
}}
"""
    body_ui = ""
    if body_field:
        bn = body_field["name"]
        body_ui = f"""
            OutlinedTextField(
                value = vm.{bn},
                onValueChange = vm::on{bn.capitalize()}Change,
                label = {{ Text({_kt_string(field_labels.get(body_field['id'], bn))}) }},
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            )"""
    body_preview = ""
    if body_field:
        body_preview = f"""
                        if (item.{body_field['name']}.isNotBlank()) {{
                            Text(item.{body_field['name']}, style = MaterialTheme.typography.bodyMedium)
                        }}"""
    files[f"app/src/main/java/{pkg_path}/MainActivity.kt"] = f"""package {pkg}

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

private val Primary = Color({_color_argb(app['theme']['primaryColor'])})
private val Secondary = Color({_color_argb(app['theme']['secondaryColor'])})

class MainActivity : ComponentActivity() {{
    override fun onCreate(savedInstanceState: Bundle?) {{
        super.onCreate(savedInstanceState)
        setContent {{
            val dark = isSystemInDarkTheme()
            val scheme = if (dark) {{
                darkColorScheme(primary = Primary, secondary = Secondary)
            }} else {{
                lightColorScheme(primary = Primary, secondary = Secondary)
            }}
            MaterialTheme(colorScheme = scheme) {{
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.{direction}) {{
                    Surface(modifier = Modifier.fillMaxSize()) {{ AppScreen() }}
                }}
            }}
        }}
    }}
}}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(vm: MainViewModel = viewModel()) {{
    val items by vm.items.collectAsState(initial = emptyList())
    val query by vm.query.collectAsState()
    val editing = vm.editing
    Scaffold(
        topBar = {{ TopAppBar(title = {{ Text({_kt_string(list_screen['title'])}) }}) }},
        floatingActionButton = {{
            if (editing == null) {{
                FloatingActionButton(
                    onClick = vm::startCreate,
                    modifier = Modifier.semantics {{ contentDescription = {_kt_string(add_label)} }},
                ) {{ Text("+") }}
            }}
        }},
    ) {{ padding ->
        if (editing != null) {{
            EditorScreen(vm, editing.id != 0L, Modifier.padding(padding))
        }} else {{
            Column(Modifier.padding(padding).padding(16.dp)) {{
                OutlinedTextField(
                    value = query,
                    onValueChange = vm::onQueryChange,
                    label = {{ Text({_kt_string(search_label)}) }},
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (items.isEmpty()) {{
                    Text(
                        {_kt_string('لا توجد عناصر بعد. اضغط + للإضافة.')},
                        modifier = Modifier.padding(top = 24.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }}
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {{
                    items(items, key = {{ it.id }}) {{ item ->
                        Card(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {{ vm.startEdit(item) }},
                        ) {{
                            Column(Modifier.padding(16.dp)) {{
                                Text(item.{title_field['name']}, style = MaterialTheme.typography.titleMedium){body_preview}
                            }}
                        }}
                    }}
                }}
            }}
        }}
    }}
}}

@Composable
fun EditorScreen(vm: MainViewModel, isExisting: Boolean, modifier: Modifier = Modifier) {{
    Column(
        modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {{
        Text({_kt_string(form_screen['title'])}, style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = vm.{title_field['name']},
            onValueChange = vm::on{title_field['name'].capitalize()}Change,
            label = {{ Text({_kt_string(field_labels.get(title_field['id'], title_field['name']))}) }},
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        ){body_ui}
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {{
            Button(onClick = vm::save) {{ Text({_kt_string(save_label)}) }}
            OutlinedButton(onClick = vm::cancelEdit) {{ Text("إلغاء") }}
            if (isExisting) {{
                TextButton(onClick = {{ vm.editing?.let(vm::delete) }}) {{
                    Text({_kt_string(delete_label)})
                }}
            }}
        }}
    }}
}}
"""
    files[f"app/src/test/java/{pkg_path}/SpecTest.kt"] = f"""package {pkg}

import org.junit.Assert.assertEquals
import org.junit.Test

class SpecTest {{
    @Test
    fun entityDefaultsAreEmpty() {{
        val item = {entity_name}({title_field['name']} = "عنوان")
        assertEquals(0L, item.id)
        assertEquals("عنوان", item.{title_field['name']})
    }}
}}
"""
    files["README.md"] = f"""# {app['name']}

تطبيق مولّد بواسطة AppForge من مواصفة JSON (قالب قائمة/نموذج + Room).
- الحزمة: `{pkg}` · الإصدار: {app['versionName']} ({app['versionCode']})
- البناء: `./gradlew assembleRelease`
- التوقيع: عبر متغيرات البيئة `APPFORGE_KEYSTORE_PATH` و`APPFORGE_KEYSTORE_PASSWORD`
  و`APPFORGE_KEY_ALIAS` و`APPFORGE_KEY_PASSWORD` فقط — لا أسرار في الكود.
"""
    files["app-spec.json"] = json.dumps(spec, ensure_ascii=False, indent=2) + "\n"
    return files


def generate(spec, out_dir):
    errors = validate_spec(spec)
    if errors:
        raise UnsupportedSpec("مواصفة غير صالحة: " + "; ".join(errors))
    files = render_files(spec)
    out = Path(out_dir)
    if out.exists():
        shutil.rmtree(out)
    for rel, content in files.items():
        dest = out / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_text(content, encoding="utf-8")
    return sorted(files)


def main(argv):
    if len(argv) != 3:
        print("الاستخدام: generate.py <spec.json> <output-dir>", file=sys.stderr)
        return 2
    spec = json.loads(Path(argv[1]).read_text(encoding="utf-8"))
    try:
        written = generate(spec, argv[2])
    except UnsupportedSpec as exc:
        print(f"رفض التوليد: {exc}", file=sys.stderr)
        return 1
    print(f"وُلّد مشروع من {len(written)} ملفًا في {argv[2]}")
    for rel in written:
        print(f"  {rel}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
