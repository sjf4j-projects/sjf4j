package org.sjf4j.backend.fastjson2.binding;

import com.alibaba.fastjson2.JSONFactory;
import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.JSONWriter;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.Binder;
import org.sjf4j.util.Asserts;

/**
 * Service provider for Fastjson2 JSON binding, selected below Gson and above
 * JSON-P by default. {@link #of(JSONReader.Context, JSONWriter.Context)} uses
 * the supplied settings; each binder copies one read context for its numeric policy.
 */
public final class Fastjson2BinderProvider implements BinderProvider {

    private static final String JSON_FACTORY_TYPE = "com.alibaba.fastjson2.JSONFactory";
    private static final boolean AVAILABLE = BinderProvider.isClassAvailable(
            JSON_FACTORY_TYPE, Fastjson2BinderProvider.class.getClassLoader());

    private final JSONReader.Context readerContext;
    private final JSONWriter.Context writerContext;

    /** Creates a discoverable provider with default Fastjson2 contexts. */
    public Fastjson2BinderProvider() {
        this.readerContext = null;
        this.writerContext = null;
    }

    /**
     * Creates a provider that copies the supplied read context for each binder.
     * @param readerContext the shared Fastjson2 read context
     * @param writerContext the shared Fastjson2 write context
     */
    public Fastjson2BinderProvider(JSONReader.Context readerContext, JSONWriter.Context writerContext) {
        this.readerContext = Asserts.notNull(readerContext, "readerContext");
        this.writerContext = Asserts.notNull(writerContext, "writerContext");
    }

    @Override
    public Format format() {
        return Format.JSON;
    }

    @Override
    public boolean isAvailable() {
        return AVAILABLE;
    }

    @Override
    public int priority() {
        return 300;
    }

    @Override
    public Binder<?, ?> create(NodeConfig config) {
        return new Fastjson2Binder(
                readerContext == null ? JSONFactory.createReadContext() : readerContext,
                writerContext == null ? JSONFactory.createWriteContext() : writerContext, config);
    }
}
