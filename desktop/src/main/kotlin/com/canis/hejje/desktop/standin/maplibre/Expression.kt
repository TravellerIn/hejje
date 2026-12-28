package org.maplibre.android.style.expressions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Any value as the style's JSON has it. */
internal fun json(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is Expression -> v.json
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Array<*> -> JsonArray(v.map(::json))
    else -> JsonPrimitive(v.toString())
}

/** A colour as CSS writes it. */
internal fun css(argb: Int) = JsonPrimitive("rgba(${argb shr 16 and 255},${argb shr 8 and 255},${argb and 255},${(argb ushr 24) / 255.0})")

class Expression internal constructor(internal val json: JsonElement) {
    class Stop(internal val at: Any, internal val value: Any)

    companion object {
        private fun of(vararg v: Any?) = Expression(JsonArray(v.map(::json)))
        private fun Array<out Stop>.flat() = flatMap { listOf(it.at, it.value) }.toTypedArray()

        fun get(name: String) = of("get", name)
        fun zoom() = of("zoom")
        fun lineProgress() = of("line-progress")
        fun linear() = of("linear")
        fun literal(v: Any) = if (v is Array<*>) of("literal", v) else Expression(json(v))
        fun color(argb: Int) = Expression(css(argb))
        fun stop(at: Any, value: Any) = Stop(at, value)
        fun eq(a: Expression, b: Expression) = of("==", a, b)
        fun toBool(a: Expression) = of("to-boolean", a)
        fun switchCase(vararg v: Expression) = of("case", *v)
        fun step(input: Expression, first: Expression, vararg stops: Stop) = of("step", input, first, *stops.flat())
        fun interpolate(how: Expression, input: Expression, vararg stops: Stop) = of("interpolate", how, input, *stops.flat())
        fun match(input: Expression, other: Expression, vararg stops: Stop) = of("match", input, *stops.flat(), other)
    }
}
