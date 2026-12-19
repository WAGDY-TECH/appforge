package com.appforge.spec

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Kotlin port of the AppSpec v1 contract (spec-engine/schema/app-spec.schema.json).
 * The JSON schema + semantic rules in spec-engine/engine/validate.py are the
 * shared contract between the CI engine (Python) and this in-app module.
 * Strict parsing (ignoreUnknownKeys = false) mirrors additionalProperties:false.
 */
@Serializable
data class AppSpec(
    val specVersion: Int,
    val app: AppInfo,
    val permissions: List<String>,
    val data: SpecData,
    val screens: List<SpecScreen>,
    val navigation: SpecNavigation,
)

@Serializable
data class AppInfo(
    val name: String,
    val packageId: String,
    val versionName: String,
    val versionCode: Int,
    val locale: String,
    val direction: String, // rtl | ltr
    val theme: SpecTheme,
)

@Serializable
data class SpecTheme(
    val primaryColor: String,
    val secondaryColor: String,
    val darkMode: String, // system | light | dark
)

@Serializable
data class SpecData(val entities: List<SpecEntity>)

@Serializable
data class SpecEntity(
    val id: String,
    val name: String,
    val fields: List<SpecField>,
)

@Serializable
data class SpecField(
    val id: String,
    val name: String,
    val type: String, // string | integer | boolean | timestamp
    val primaryKey: Boolean,
    val required: Boolean,
    val searchable: Boolean,
)

@Serializable
data class SpecScreen(
    val id: String,
    val title: String,
    val type: String, // list | detail | form | settings
    val entity: String? = null,
    val components: List<SpecComponent>,
)

@Serializable
data class SpecComponent(
    val id: String,
    val type: String, // searchField | list | textField | button | fab | text
    val label: String,
    val field: String? = null,
    val action: SpecAction? = null,
)

@Serializable
data class SpecAction(
    val type: String, // navigate | save | delete | back | create
    val target: String? = null,
)

@Serializable
data class SpecNavigation(
    val startScreen: String,
    val routes: List<SpecRoute>,
)

@Serializable
data class SpecRoute(val from: String, val to: String, val trigger: String)

object SpecJson {
    val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
        explicitNulls = false
    }

    fun parse(text: String): AppSpec = json.decodeFromString<AppSpec>(text)
    fun encode(spec: AppSpec): String = json.encodeToString(spec)
}

/** Semantic validation ported 1:1 from spec-engine/engine/validate.py. */
object SpecValidator {
    val ALLOWED_PERMISSIONS = setOf(
        "android.permission.INTERNET",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.CAMERA",
        "android.permission.READ_MEDIA_IMAGES",
    )
    private val RESERVED = setOf(
        "abstract", "actual", "as", "assert", "boolean", "break", "byte", "case",
        "catch", "char", "class", "const", "continue", "data", "default", "do",
        "double", "else", "enum", "expect", "false", "final", "finally", "float",
        "for", "fun", "goto", "if", "implements", "import", "in", "instanceof",
        "int", "interface", "internal", "is", "it", "long", "native", "new",
        "null", "object", "package", "private", "protected", "public", "return",
        "sealed", "short", "static", "super", "switch", "this", "throw", "throws",
        "transient", "true", "try", "typealias", "typeof", "val", "var", "void",
        "volatile", "when", "while",
    )
    private val PACKAGE_RE = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
    private val HEX_RE = Regex("^#[0-9A-Fa-f]{6}$")
    private val ID_RE = Regex("^[a-z][a-zA-Z0-9_]*$")
    private val SCREEN_TYPES = setOf("list", "detail", "form", "settings")
    private val COMPONENT_TYPES = setOf("searchField", "list", "textField", "button", "fab", "text")
    private val ACTION_TYPES = setOf("navigate", "save", "delete", "back", "create")
    private val FIELD_TYPES = setOf("string", "integer", "boolean", "timestamp")

    private fun duplicates(values: List<String>): List<String> =
        values.groupBy { it }.filterValues { it.size > 1 }.keys.sorted()

    /** Returns Arabic error strings; empty means valid. */
    fun validate(spec: AppSpec): List<String> {
        val errors = mutableListOf<String>()
        if (spec.specVersion != 1) errors += "specVersion يجب أن يكون 1"
        val app = spec.app
        if (app.name.isBlank() || app.name.length > 50) errors += "اسم التطبيق غير صالح"
        if (!PACKAGE_RE.matches(app.packageId)) {
            errors += "packageId غير صالح: ${app.packageId}"
        } else {
            val bad = app.packageId.split(".").filter { it in RESERVED }
            if (bad.isNotEmpty()) errors += "packageId يحتوي كلمات محجوزة: $bad"
        }
        if (app.direction !in setOf("rtl", "ltr")) errors += "direction يجب أن يكون rtl أو ltr"
        if (!HEX_RE.matches(app.theme.primaryColor)) errors += "لون أساسي غير صالح: ${app.theme.primaryColor}"
        if (!HEX_RE.matches(app.theme.secondaryColor)) errors += "لون مساند غير صالح: ${app.theme.secondaryColor}"
        if (app.theme.darkMode !in setOf("system", "light", "dark")) errors += "darkMode غير صالح"
        if (app.versionCode < 1) errors += "versionCode يجب أن يكون >= 1"

        for (perm in spec.permissions) {
            if (perm !in ALLOWED_PERMISSIONS) errors += "صلاحية غير مسموحة: $perm"
        }
        if (spec.permissions.size != spec.permissions.toSet().size) errors += "صلاحيات مكررة"

        val entities = spec.data.entities
        if (entities.isEmpty()) errors += "يجب وجود كيان واحد على الأقل"
        duplicates(entities.map { it.id }).forEach { errors += "معرّف كيان مكرر: $it" }
        val fieldsByEntity = mutableMapOf<String, Set<String>>()
        for (entity in entities) {
            if (!ID_RE.matches(entity.id)) errors += "معرّف كيان غير صالح: ${entity.id}"
            if (entity.fields.isEmpty()) errors += "الكيان ${entity.id} بلا حقول"
            fieldsByEntity[entity.id] = entity.fields.map { it.id }.toSet()
            duplicates(entity.fields.map { it.id }).forEach {
                errors += "معرّف حقل مكرر في ${entity.id}: $it"
            }
            val pks = entity.fields.filter { it.primaryKey }
            if (pks.size != 1) {
                errors += "الكيان ${entity.id} يجب أن يملك مفتاحًا أساسيًا واحدًا بالضبط، وجد ${pks.size}"
            } else if (pks[0].type != "integer") {
                errors += "المفتاح الأساسي في ${entity.id} يجب أن يكون integer"
            }
            for (f in entity.fields) {
                if (f.type !in FIELD_TYPES) errors += "نوع حقل غير صالح: ${entity.id}.${f.id} = ${f.type}"
                if (f.searchable && f.type != "string") {
                    errors += "الحقل القابل للبحث ${entity.id}.${f.id} يجب أن يكون string"
                }
            }
        }

        val screens = spec.screens
        if (screens.isEmpty()) errors += "يجب وجود شاشة واحدة على الأقل"
        duplicates(screens.map { it.id }).forEach { errors += "معرّف شاشة مكرر: $it" }
        val screenSet = screens.map { it.id }.toSet()
        val componentIds = mutableListOf<String>()
        for (screen in screens) {
            if (!ID_RE.matches(screen.id)) errors += "معرّف شاشة غير صالح: ${screen.id}"
            if (screen.type !in SCREEN_TYPES) errors += "نوع شاشة غير صالح: ${screen.id} = ${screen.type}"
            if (screen.components.isEmpty()) errors += "الشاشة ${screen.id} بلا مكوّنات"
            val entityId = screen.entity
            if (entityId != null && entityId !in fieldsByEntity) {
                errors += "الشاشة ${screen.id} تشير إلى كيان غير موجود: $entityId"
            }
            for (comp in screen.components) {
                componentIds += comp.id
                if (comp.type !in COMPONENT_TYPES) errors += "نوع مكوّن غير صالح: ${comp.id} = ${comp.type}"
                if (comp.label.isBlank() || comp.label.length > 80) errors += "نص مكوّن غير صالح: ${comp.id}"
                val field = comp.field
                if (field != null) {
                    if (entityId == null) {
                        errors += "المكوّن ${comp.id} يشير إلى حقل $field لكن شاشته بلا كيان"
                    } else if (field !in (fieldsByEntity[entityId] ?: emptySet())) {
                        errors += "المكوّن ${comp.id} يشير إلى حقل غير موجود: $entityId.$field"
                    }
                }
                val action = comp.action
                if (action != null) {
                    if (action.type !in ACTION_TYPES) errors += "نوع إجراء غير صالح: ${comp.id} = ${action.type}"
                    if (action.type in setOf("navigate", "create")) {
                        val target = action.target
                        if (target.isNullOrBlank()) {
                            errors += "المكوّن ${comp.id}: إجراء تنقّل بلا هدف"
                        } else if (target !in screenSet) {
                            errors += "المكوّن ${comp.id} يتنقّل إلى شاشة غير موجودة: $target"
                        }
                    }
                }
            }
        }
        duplicates(componentIds).forEach { errors += "معرّف مكوّن مكرر: $it" }

        val nav = spec.navigation
        if (nav.startScreen !in screenSet) errors += "شاشة البداية غير موجودة: ${nav.startScreen}"
        for (route in nav.routes) {
            if (route.from !in screenSet) errors += "مسار تنقّل from إلى شاشة غير موجودة: ${route.from}"
            if (route.to !in screenSet) errors += "مسار تنقّل to إلى شاشة غير موجودة: ${route.to}"
        }
        return errors
    }

    /** Parse + validate; throws IllegalArgumentException with Arabic message. */
    fun parseAndValidate(text: String): AppSpec {
        val spec = try {
            SpecJson.parse(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("مواصفة JSON غير صالحة: ${e.message}")
        }
        val errors = validate(spec)
        require(errors.isEmpty()) { "مواصفة مرفوضة: " + errors.joinToString("؛ ") }
        return spec
    }
}
