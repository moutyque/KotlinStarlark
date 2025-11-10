
import net.starlark.java.eval.*
import net.starlark.java.syntax.*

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
