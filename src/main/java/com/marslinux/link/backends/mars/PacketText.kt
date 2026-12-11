package com.marslinux.link.backends.mars

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun packetText(type: String, body: JsonObject, id: Long): String = buildJsonObject {
    put("id", id)
    put("type", type)
    put("body", body)
}.toString()
