import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.SerializableString;
import tools.jackson.core.io.CharacterEscapes;
import tools.jackson.core.io.SerializedString;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonWriteFeature;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.List;

class CheckStringOutput {
    public static void main(String[] args) throws Exception {
        var output = new DataOutputStream(System.out);
        for (JsonFactory factory : List.of(
                new JsonFactory(),
                JsonFactory.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build(),
                JsonFactory.builder().disable(JsonWriteFeature.COMBINE_UNICODE_SURROGATES_IN_UTF8).build(),
                JsonFactory.builder().characterEscapes(new CustomEscapes()).build())) {
            for (String piece : List.of("a", "α", "王", "😀", "\"", "\\", "\t", "@", "\uD800", "\uDC00")) {
                for (int length : new int[]{0, 1, 2, 30, 31, 32, 33, 63, 64, 65, 256, 1024, 8000}) {
                    String value = "x".repeat(length) + piece;
                    for (int padding : new int[]{0, 7945, 7996, 8000}) {
                        var bytes = new ByteArrayOutputStream();
                        try (var generator = factory.createGenerator(ObjectWriteContext.empty(), bytes)) {
                            generator.writeStartArray();
                            generator.writeString("0".repeat(padding));
                            generator.writeString(value);
                            generator.writeString((String) null);
                            generator.writeEndArray();
                        } catch (RuntimeException exception) {
                            output.writeUTF(exception.getClass().getName());
                            output.writeUTF(exception.getMessage());
                        }
                        output.writeInt(bytes.size());
                        bytes.writeTo(output);
                    }
                }
            }
        }
        output.flush();
    }

    private static final class CustomEscapes extends CharacterEscapes {
        private final int[] ascii = standardAsciiEscapesForJSON();

        CustomEscapes() {
            ascii['@'] = ESCAPE_CUSTOM;
        }

        @Override
        public int[] getEscapeCodesForAscii() {
            return ascii;
        }

        @Override
        public SerializableString getEscapeSequence(int ch) {
            return ch == '@' || ch == '王' ? new SerializedString("\\u%04x".formatted(ch)) : null;
        }
    }
}
