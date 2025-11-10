import net.starlark.java.eval.*
import net.starlark.java.syntax.*

// 1. Define your event data class
data class Event(val name: String, val data: Map<String, Any>)

// 2. Convert Event to Starlark-compatible dict
fun Event.toStarlarkDict(): Dict<String, Any> {
    return Dict.builder<String, Any>()
        .put("name", name)
        .put("data", Dict.immutableCopyOf(data))
        .buildImmutable()
}

// 3. Simple Starlark executor
class StarlarkExecutor {
    fun processEvent(event: Event, script: String): Event {
        // Parse the script
        val input = ParserInput.fromString(script, "script.star")
        val file = StarlarkFile.parse(input)

        // Create execution environment
        val mutability = Mutability.create("exec")
        val thread = StarlarkThread(mutability, StarlarkSemantics.DEFAULT)
        val module = Module.create()

        // Compile and execute
        val program = Program.compileFile(file, module)
        Starlark.execFileProgram(program, module, thread)

        // Get the on_event function
        val onEvent = module.getGlobal("on_event") as? StarlarkFunction
            ?: throw IllegalStateException("on_event function not found")

        // Call it with the event
        val result = Starlark.call(
            thread,
            onEvent,
            listOf(event.toStarlarkDict()),
            emptyMap()
        )

        // Extract modified event data from result
        @Suppress("UNCHECKED_CAST")
        val resultDict = result as? Dict<String, Any>
            ?: throw IllegalStateException("on_event must return a dict")

        return Event(
            name = resultDict["name"] as String,
            data = (resultDict["data"] as Dict<String, Any>).toMap()
        )
    }
}

// 4. Usage
fun main() {
    // Create an event
    val event = Event(
        name = "user.login",
        data = mapOf("user_id" to StarlarkInt.of(123), "ip" to "192.168.1.1")
    )

    // Define a Starlark script
    val script = """
        def on_event(event):
            # Transform the event
            return {
                "name": event["name"].upper(),
                "data": {
                    "user_id": event["data"]["user_id"],
                    "ip": event["data"]["ip"],
                    "processed": True
                }
            }
    """.trimIndent()

    // Execute
    val executor = StarlarkExecutor()
    val processedEvent = executor.processEvent(event, script)

    // Print result
    println("Original: $event")
    println("Processed: $processedEvent")
    // Output:
    // Original: Event(name=user.login, data={user_id=123, ip=192.168.1.1})
    // Processed: Event(name=USER.LOGIN, data={user_id=123, ip=192.168.1.1, processed=true})
}
