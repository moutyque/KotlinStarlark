import net.starlark.java.annot.Param
import net.starlark.java.annot.StarlarkBuiltin
import net.starlark.java.annot.StarlarkMethod
import net.starlark.java.eval.*
import net.starlark.java.syntax.*



// 2. Custom Starlark built-in for event utilities
@StarlarkBuiltin(
    name = "event_utils",
    doc = "Utility functions for event processing"
)
object EventUtils : StarlarkValue {

    @StarlarkMethod(
        name = "upper",
        doc = "Convert event name to uppercase",
        parameters = [Param(name = "name", doc = "Event name")],
        useStarlarkThread = false
    )
    fun upper(name: String): String {
        return name.uppercase()
    }

    @StarlarkMethod(
        name = "enrich",
        doc = "Add timestamp and version to event data",
        parameters = [
            Param(name = "data", doc = "Event data dictionary"),
            Param(name = "version", doc = "Schema version", defaultValue = "\"1.0\"")
        ],
        useStarlarkThread = false
    )
    fun enrich(data: Dict<String, Any>, version: String): Dict<String, Any> {
        return Dict.builder<String, Any>()
            .putAll(data)
            .put("timestamp", StarlarkInt.of(System.currentTimeMillis()))
            .put("version", version)
            .buildImmutable()
    }

    @StarlarkMethod(
        name = "validate",
        doc = "Check if event has required fields",
        parameters = [
            Param(name = "event", doc = "Event dictionary"),
            Param(name = "required_fields", doc = "List of required field names")
        ],
        useStarlarkThread = false
    )
    fun validate(event: Dict<String, Any>, requiredFields: StarlarkList<String>): Boolean {
        val data = event["data"] as? Dict<*, *> ?: return false
        return requiredFields.all { field -> data.containsKey(field) }
    }

    }

// 3. Logger built-in for debugging
@StarlarkBuiltin(
    name = "logger",
    doc = "Logging utilities for script debugging"
)
object Logger : StarlarkValue {

    @StarlarkMethod(
        name = "info",
        doc = "Log an info message",
        parameters = [Param(name = "message", doc = "Message to log")],
        useStarlarkThread = false
    )
    fun info(message: String) {
        println("[INFO] $message")
    }

    @StarlarkMethod(
        name = "debug",
        doc = "Log event details",
        parameters = [Param(name = "event", doc = "Event to log")],
        useStarlarkThread = false
    )
    fun debug(event: Dict<String, Any>) {
        println("[DEBUG] Event: ${event["name"]}, Data: ${event["data"]}")
    }

    override fun repr(printer: Printer) {
        printer.append("<module 'logger'>")
    }
}

// 4. Starlark executor with custom built-ins
class StarlarkExecutorBuiltin {

    fun processEvent(event: Event, script: String): Event {
        // Parse
        val input = ParserInput.fromString(script, "script.star")
        val file = StarlarkFile.parse(input)

        if (!file.ok()) {
            throw IllegalArgumentException("Syntax errors: ${file.errors()}")
        }

        // Create environment with custom built-ins
        val mutability = Mutability.create("exec")
        val thread = StarlarkThread(mutability, StarlarkSemantics.DEFAULT)
        val module = Module.create()

        // Register built-ins in module
        module.setGlobal("event_utils", EventUtils)
        module.setGlobal("logger", Logger)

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

// 5. Example usage
fun main() {
    val executor = StarlarkExecutorBuiltin()

    val event = Event(
        "user.login",
        mapOf("user_id" to StarlarkInt.of(123), "email" to "user@example.com")
    )

    val script = """
        def on_event(event):
            # Use built-in utilities
            logger.info("Processing event: " + event["name"])
            
            # Validate required fields
            if not event_utils.validate(event, ["user_id", "email"]):
                logger.info("Validation failed")
                return event
            
            # Transform event name
            new_name = event_utils.upper(event["name"])
            
            # Enrich event data
            enriched_data = event_utils.enrich(event["data"], "2.0")
            
            logger.debug({"name": new_name, "data": enriched_data})
            
            return {
                "name": new_name,
                "data": enriched_data
            }
    """.trimIndent()

    val result = executor.processEvent(event, script)
    println("\nFinal result: $result")
}
