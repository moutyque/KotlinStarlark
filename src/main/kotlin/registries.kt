import net.starlark.java.annot.Param
import net.starlark.java.annot.StarlarkBuiltin
import net.starlark.java.annot.StarlarkMethod
import net.starlark.java.eval.*
import net.starlark.java.syntax.*
import java.util.concurrent.ConcurrentHashMap

// 4. Module registry for load() support
class ModuleRegistry {
    private val modules = ConcurrentHashMap<String, Module>()

    fun register(name: String, module: Module) {
        modules[name] = module
    }

    fun get(name: String): Module? = modules[name]

    fun createModule(name: String, script: String): Module {
        val input = ParserInput.fromString(script, "$name.star")
        val file = StarlarkFile.parse(input)

        if (!file.ok()) {
            throw IllegalArgumentException("Syntax errors in $name: ${file.errors()}")
        }

        val mutability = Mutability.create(name)
        val thread = StarlarkThread(mutability, StarlarkSemantics.DEFAULT)
        val module = Module.create()

        // Add built-ins to library modules too
        module.setGlobal("event_utils", EventUtils)
        module.setGlobal("logger", Logger)

        // Set up load function for nested imports
        thread.setLoader { loadPath ->
            val loaded = get(loadPath)
                ?: throw EvalException("Module not found: $loadPath")
            loaded
        }

        val program = Program.compileFile(file, module)
        Starlark.execFileProgram(program, module, thread)

        register(name, module)
        return module
    }
}

// 5. Starlark executor with load support
class StarlarkExecutorRegistry(private val registry: ModuleRegistry) {

    fun processEvent(event: Event, script: String): Event {
        // Parse
        val input = ParserInput.fromString(script, "main.star")
        val file = StarlarkFile.parse(input)

        if (!file.ok()) {
            throw IllegalArgumentException("Syntax errors: ${file.errors()}")
        }

        // Create environment
        val mutability = Mutability.create("exec")
        val thread = StarlarkThread(mutability, StarlarkSemantics.DEFAULT)
        val module = Module.create()

        // Register built-ins
        module.setGlobal("event_utils", EventUtils)
        module.setGlobal("logger", Logger)

        // Set up load function
        thread.setLoader { loadPath ->
            val loadedModule = registry.get(loadPath)
                ?: throw EvalException("Module not found: $loadPath. Available: ${registry.getAvailableModules()}")
            loadedModule
        }

        // Compile and execute
        val program = Program.compileFile(file, module)
        Starlark.execFileProgram(program, module, thread)

        // Call on_event function
        val onEvent = module.getGlobal("on_event") as? StarlarkFunction
            ?: throw IllegalStateException("on_event function not found")

        val eventDict = Dict.builder<String, Any>()
            .put("name", event.name)
            .put("data", Dict.immutableCopyOf(event.data))
            .buildImmutable()

        val result = Starlark.call(thread, onEvent, listOf(eventDict), emptyMap())

        @Suppress("UNCHECKED_CAST")
        val resultDict = result as? Dict<String, Any>
            ?: throw IllegalStateException("on_event must return a dict")

        // Convert back to Event
        return Event(
            resultDict["name"] as String,
            (resultDict["data"] as Dict<*, *>).entries.associate {
                it.key as String to it.value!!
            }
        )
    }
}

// Extension to get available modules
fun ModuleRegistry.getAvailableModules(): List<String> {
    return this::class.java.getDeclaredField("modules")
        .apply { isAccessible = true }
        .get(this)
        .let { it as ConcurrentHashMap<String, Module> }
        .keys
        .toList()
}

// 6. Example usage with load()
fun main() {
    val registry = ModuleRegistry()

    // Register helper library modules
    registry.createModule("validators", """
        def validate_email(email):
            '''Check if email looks valid'''
            return "@" in email and "." in email
        
        def validate_user_id(user_id):
            '''Check if user_id is positive'''
            return user_id > 0
        
        def validate_event(event, required_fields):
            '''Validate event has all required fields'''
            data = event["data"]
            for field in required_fields:
                if field not in data:
                    logger.info("Missing field: " + field)
                    return False
            return True
    """.trimIndent())

    registry.createModule("transformers", """
        load("validators", "validate_email")
        
        def sanitize_email(email):
            '''Convert email to lowercase and trim'''
            if validate_email(email):
                return email.lower().strip()
            return email
        
        def normalize_name(name):
            '''Convert name to title case'''
            return name.title()
        
        def add_metadata(data, user_type="standard"):
            '''Add standard metadata to event data'''
            enriched = event_utils.enrich(data, "2.0")
            result = dict(enriched)
            result["user_type"] = user_type
            result["processed"] = True
            return result
    """.trimIndent())

    registry.createModule("filters", """
        def should_process(event):
            '''Determine if event should be processed'''
            name = event["name"]
            return name.startswith("user.") or name.startswith("admin.")
        
        def is_high_priority(event):
            '''Check if event is high priority'''
            priority_events = ["user.login", "user.signup", "admin.delete"]
            return event["name"] in priority_events
    """.trimIndent())

    // Main processing script using load()
    val mainScript = """
        load("validators", "validate_email", "validate_event")
        load("transformers", "sanitize_email", "normalize_name", "add_metadata")
        load("filters", "should_process", "is_high_priority")
        
        def on_event(event):
            logger.info("Processing: " + event["name"])
            
            # Check if we should process this event
            if not should_process(event):
                logger.info("Skipping event type: " + event["name"])
                return event
            
            # Validate required fields
            if not validate_event(event, ["user_id", "email"]):
                logger.info("Validation failed")
                return event
            
            # Get event data
            data = event["data"]
            
            # Transform email
            if "email" in data:
                data = dict(data)  # Make mutable copy
                data["email"] = sanitize_email(data["email"])
            
            # Transform name if present
            if "name" in data:
                data["name"] = normalize_name(data["name"])
            
            # Add metadata
            user_type = "premium" if is_high_priority(event) else "standard"
            enriched_data = add_metadata(data, user_type)
            
            # Transform event name
            new_name = event_utils.upper(event["name"])
            
            logger.debug({"name": new_name, "data": enriched_data})
            
            return {
                "name": new_name,
                "data": enriched_data
            }
    """.trimIndent()

    val executor = StarlarkExecutorRegistry(registry)

    // Test event
    val event = Event(
        "user.login",
        mapOf(
            "user_id" to StarlarkInt.of(123),
            "email" to "  USER@EXAMPLE.COM  ",
            "name" to "john doe"
        )
    )

    println("Input event: $event\n")
    val result = executor.processEvent(event, mainScript)
    println("\nFinal result: $result")
}
