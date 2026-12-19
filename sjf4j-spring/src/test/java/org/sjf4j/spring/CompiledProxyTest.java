package org.sjf4j.spring;

import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import javax.sql.rowset.CachedRowSet;
import javax.sql.rowset.RowSetMetaDataImpl;
import javax.sql.rowset.RowSetProvider;
import java.sql.Types;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompiledProxyTest {

    @Test
    void compiledBeansSupportClassBasedProxies() throws Exception {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(PlainSpringIntegrationTest.AppConfig.class)) {
            AtomicInteger calls = new AtomicInteger();
            SpringFixtures.UserMapper mapper = proxy(context, SpringFixtures.UserMapper.class, calls);
            SpringFixtures.UserNavigator navigator = proxy(context, SpringFixtures.UserNavigator.class, calls);
            SpringFixtures.UserBinder binder = proxy(context, SpringFixtures.UserBinder.class, calls);
            SpringFixtures.UserValidator validator = proxy(context, SpringFixtures.UserValidator.class, calls);
            SpringFixtures.UserJdbcMapper jdbcMapper = proxy(context, SpringFixtures.UserJdbcMapper.class, calls);

            assertEquals("Ada", mapper.toDto(new SpringFixtures.User("Ada")).name);
            assertEquals("Ada", navigator.name(Map.of("name", "Ada")));
            assertEquals("Ada", binder.read("{\"name\":\"Ada\"}").name);
            assertTrue(validator.valid(Map.of("name", "Ada")));

            try (CachedRowSet rows = RowSetProvider.newFactory().createCachedRowSet()) {
                RowSetMetaDataImpl metadata = new RowSetMetaDataImpl();
                metadata.setColumnCount(1);
                metadata.setColumnName(1, "name");
                metadata.setColumnLabel(1, "name");
                metadata.setColumnType(1, Types.VARCHAR);
                rows.setMetaData(metadata);
                rows.moveToInsertRow();
                rows.updateString(1, "Ada");
                rows.insertRow();
                rows.moveToCurrentRow();
                rows.beforeFirst();
                assertEquals("Ada", jdbcMapper.users(rows).get(0).name);
            }
            assertEquals(5, calls.get());
        }
    }

    private static <T> T proxy(AnnotationConfigApplicationContext context, Class<T> type,
                               AtomicInteger calls) {
        ProxyFactory factory = new ProxyFactory(context.getBean(type));
        factory.setProxyTargetClass(true);
        factory.addAdvice((MethodInterceptor) invocation -> {
            calls.incrementAndGet();
            return invocation.proceed();
        });
        T proxy = type.cast(factory.getProxy());
        assertTrue(AopUtils.isCglibProxy(proxy));
        return proxy;
    }
}
