package com.picacompose.maccmsapi.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * 苹果CMS 是各站自己改的，同一字段不同站给的 JSON 类型能不一样：
 * `vod_id` 实测是字符串 `"164875"`，别的站可能给数字；`limit` 这里是 `20`（数字），
 * 文档里记的却是字符串。按死一种类型，换一个采集站就解析炸。
 *
 * 所以这几个字段统一用宽松序列化：数字、字符串、null 都收。
 */
object FlexibleString : KSerializer<String> {
    override val descriptor =
        PrimitiveSerialDescriptor("com.picacompose.FlexibleString", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val input = decoder as? JsonDecoder ?: return decoder.decodeString()
        return when (val element = input.decodeJsonElement()) {
            is JsonNull -> ""
            is JsonPrimitive -> element.content
            else -> element.toString()
        }
    }

    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

/** 同 [FlexibleString]，但取值是整数；实在转不动就当 0。 */
object FlexibleInt : KSerializer<Int> {
    override val descriptor =
        PrimitiveSerialDescriptor("com.picacompose.FlexibleInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int {
        val input = decoder as? JsonDecoder ?: return decoder.decodeInt()
        return when (val element = input.decodeJsonElement()) {
            is JsonPrimitive -> element.intOrNull ?: element.content.trim().toIntOrNull() ?: 0
            else -> 0
        }
    }

    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}
