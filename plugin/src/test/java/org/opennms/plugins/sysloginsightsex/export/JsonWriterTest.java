package org.opennms.plugins.sysloginsightsex.export;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class JsonWriterTest {

    @Test
    void writesNestedValuesWithEscaping() {
        final String json = new JsonWriter().beginObject()
                .field("a", 1)
                .field("s", "q\"\\\n<x>")
                .field("n", null)
                .field("l", List.of(1L, 2L))
                .name("o").beginObject().field("b", true).endObject()
                .name("arr").beginArray().beginObject().endObject().beginObject().endObject().endArray()
                .field("d", 12.5)
                .endObject().toString();
        assertEquals("{\"a\":1,\"s\":\"q\\\"\\\\\\n\\u003cx>\",\"n\":null,\"l\":[1,2],\"o\":{\"b\":true},"
                + "\"arr\":[{},{}],\"d\":12.5000}", json);
    }
}
