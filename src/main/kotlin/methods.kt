import net.starlark.java.annot.Param
import net.starlark.java.annot.StarlarkBuiltin
import net.starlark.java.annot.StarlarkMethod
import net.starlark.java.eval.Dict
import net.starlark.java.eval.Printer
import net.starlark.java.eval.StarlarkInt
import net.starlark.java.eval.StarlarkList
import net.starlark.java.eval.StarlarkValue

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
