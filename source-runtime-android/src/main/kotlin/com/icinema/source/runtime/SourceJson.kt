package com.icinema.source.runtime

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.icinema.source.api.*

/** Strict boundary decoding; Gson reflection must not bypass Kotlin constructors/nullability. */
internal class SourceJson(private val providerId: String) {
    fun categories(value: JsonElement): List<ContentCategory> = value.asJsonArray.map {
        val o = it.asJsonObject
        ContentCategory(CategoryRef(providerId, o.text("id")), o.text("name"),
            o.optionalText("parentId")?.let { id -> CategoryRef(providerId, id) })
    }.also { require(it.distinctBy { c -> c.ref }.size == it.size) }

    fun page(value: JsonElement): ContentPage<ContentCard> {
        val o = value.asJsonObject
        val next = o.get("next")?.takeUnless { it.isJsonNull }?.asJsonObject?.let {
            when (it.text("kind")) {
                "number" -> PageToken.Number(it.integer("value"))
                "cursor" -> PageToken.Cursor(it.text("value"))
                else -> error("Invalid page token")
            }
        }
        return ContentPage(o.getAsJsonArray("items").map { card(it.asJsonObject) }, next)
    }

    private fun card(o: JsonObject): ContentCard = ContentCard(
        ref = ContentRef(providerId, o.text("id")), title = o.text("title"),
        posterUrl = o.optionalText("posterUrl"), thumbnailUrl = o.optionalText("thumbnailUrl"),
        year = o.optionalText("year"), category = o.optionalText("categoryId")?.let { CategoryRef(providerId, it) },
        kind = o.optionalText("kind"), total = o.get("total")?.takeUnless { it.isJsonNull }?.let {
            o.integer("total").also { n -> require(n >= 0) }
        }
    )

    fun detail(value: JsonElement): ContentDetail {
        val o = value.asJsonObject
        val options = o.getAsJsonArray("options").map { option ->
            val p = option.asJsonObject
            val episodes = p.getAsJsonArray("episodes").map { episode ->
                val e = episode.asJsonObject
                Episode(e.text("id"), e.text("title"), e.integer("order").also { require(it >= 0) },
                    e.get("resource")?.takeUnless { it.isJsonNull }?.let(::resource))
            }
            require(episodes.distinctBy { it.id }.size == episodes.size)
            require(episodes.distinctBy { it.order }.size == episodes.size)
            PlaybackOption(p.text("id"), p.text("name"), episodes)
        }
        require(options.distinctBy { it.id }.size == options.size)
        return ContentDetail(card(o.getAsJsonObject("card")), o.optionalText("summary"),
            o.strings("actors"), o.strings("directors"), o.optionalText("area"), options)
    }

    fun resource(value: JsonElement): PlaybackResource {
        val o = value.asJsonObject
        require(o.text("mediaType") == "HLS")
        return PlaybackResource(o.text("url"))
    }
}

internal fun JsonObject.text(key: String): String {
    val v = get(key)
    require(v != null && v.isJsonPrimitive && v.asJsonPrimitive.isString)
    return v.asString.also { require(it.isNotBlank()) }
}

internal fun JsonObject.optionalText(key: String): String? = get(key)?.takeUnless { it.isJsonNull }?.let {
    require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
    it.asString.takeIf(String::isNotBlank)
}

internal fun JsonObject.integer(key: String): Int {
    val v = get(key)
    require(v != null && v.isJsonPrimitive && v.asJsonPrimitive.isNumber)
    return v.asBigDecimal.intValueExact()
}

private fun JsonObject.strings(key: String): List<String> = getAsJsonArray(key).map {
    require(it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString.isNotBlank())
    it.asString
}
