package org.sjf4j.binding.contract;

import static org.junit.jupiter.api.Assertions.assertNull;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.StreamingGenerator;
import java.io.StringReader;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Portable streaming-binding behavior. Subclasses opt parser bindings into this contract. */
public abstract class JsonBindingContract {

    protected abstract Binder<?, ?> binding(NodeConfig config);

    @Test
    void readerAndWriterExposeStructuralJson() throws Exception {
        Binder<?, ?> binding = binding(NodeConfig.DEFAULT);
        StringWriter output = new StringWriter();
        {
            StreamingGenerator generator = binding.createGenerator(output);
            try {
                generator.start();
                generator.writeObjectStart();
                generator.writeName("items");
                generator.writeArrayStart();
                generator.writeIntValue(1);
                generator.writeArraySeparator();
                generator.writeStringValue("x");
                generator.writeArrayEnd();
                generator.writeName("ok", true);
                generator.writeBoolean(true);
                generator.writeObjectEnd();
                generator.end();

            } finally {
                generator.close();
            }
        }
        {
            StreamingParser parser = binding.createParser(new StringReader(output.toString()));
            try {
                parser.start();
                assertTrue(parser.beginObject());
                assertEquals("items", parser.nextName());
                assertTrue(parser.beginArray());
                assertEquals(1, parser.readIntValue());
                assertEquals("x", parser.readString());
                assertFalse(parser.nextElement());
                assertEquals("ok", parser.nextName());
                assertTrue(parser.readBooleanValue());
                assertNull(parser.nextName());
                parser.end();

            } finally {
                parser.close();
            }
        }
    }

}
