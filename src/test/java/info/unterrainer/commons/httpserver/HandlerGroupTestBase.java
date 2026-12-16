package info.unterrainer.commons.httpserver;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.BeforeEach;

import info.unterrainer.commons.httpserver.daos.CoreDao;
import info.unterrainer.commons.httpserver.daos.DaoTransaction;
import info.unterrainer.commons.httpserver.daos.DaoTransactionManager;
import info.unterrainer.commons.httpserver.daos.ParamMap;
import info.unterrainer.commons.httpserver.daos.TenantData;
import info.unterrainer.commons.httpserver.enums.Attribute;
import info.unterrainer.commons.httpserver.enums.Endpoint;
import info.unterrainer.commons.httpserver.enums.QueryField;
import info.unterrainer.commons.httpserver.jsons.ListJson;
import info.unterrainer.commons.rdbutils.entities.BasicJpa;
import info.unterrainer.commons.serialization.jsonmapper.JsonMapper;
import info.unterrainer.commons.serialization.jsons.BasicJson;
import info.unterrainer.commons.serialization.objectmapper.ObjectMapper;
import io.javalin.core.security.Role;
import io.javalin.http.Context;

/**
 * Drives the handlers of a {@link GenericHandlerGroup} without a server or a
 * database. Fake DAO, transaction and executor record what happens to them into
 * one event list, so order and number of the calls can be checked.
 */
abstract class HandlerGroupTestBase {

	public static class FakeJpa extends BasicJpa {
	}

	public static class TestJson extends BasicJson {
	}

	/** The fake "entity manager": records that were written but not committed yet. */
	static class FakeManager {
		final List<FakeJpa> pending = new ArrayList<>();
	}

	protected final List<String> events = Collections.synchronizedList(new ArrayList<>());
	protected boolean endThrows;
	protected boolean rollbackThrows;
	protected boolean rowMissing;
	/** Thrown by the DAO methods that read a list or create a record. */
	protected RuntimeException daoFailure;
	protected HandlerExtensions<FakeJpa, TestJson, FakeManager> extensions;
	protected GenericHandlerGroup<FakeJpa, TestJson, FakeManager> group;

	@BeforeEach
	public void beforeEach() {
		events.clear();
		endThrows = false;
		rollbackThrows = false;
		rowMissing = false;
		daoFailure = null;
		extensions = new HandlerExtensions<>();
		group = new GenericHandlerGroup<>(new FakeDao(), FakeJpa.class, TestJson.class, JsonMapper.create(),
				new CopyingObjectMapper(), "tests", List.of(Endpoint.ALL), List.of(), extensions, List.of(),
				new LinkedHashMap<Endpoint, Role[]>(), new RecordingExecutor());
	}

	protected void invoke(final String handler, final Context ctx) throws Exception {
		invoke(group, handler, ctx);
	}

	protected static void invoke(final GenericHandlerGroup<?, ?, ?> group, final String handler, final Context ctx)
			throws Exception {
		Method m = GenericHandlerGroup.class.getDeclaredMethod(handler, Context.class);
		m.setAccessible(true);
		try {
			m.invoke(group, ctx);
		} catch (InvocationTargetException e) {
			if (e.getCause() instanceof Exception)
				throw (Exception) e.getCause();
			throw e;
		}
	}

	protected Context context() throws Exception {
		return context("1");
	}

	protected Context context(final String id) throws Exception {
		Map<String, Object> attributes = new HashMap<>();
		HttpServletRequest req = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> {
					switch (method.getName()) {
					case "getAttribute":
						return attributes.get(args[0]);
					case "setAttribute":
						attributes.put((String) args[0], args[1]);
						return null;
					case "removeAttribute":
						attributes.remove(args[0]);
						return null;
					case "getRequestURL":
						return new StringBuffer("http://localhost/tests");
					case "getAttributeNames":
						return Collections.enumeration(new ArrayList<>(attributes.keySet()));
					default:
						return defaultValue(method.getReturnType());
					}
				});
		HttpServletResponse res = (HttpServletResponse) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { HttpServletResponse.class },
				(proxy, method, args) -> defaultValue(method.getReturnType()));
		Context ctx = new Context(req, res, Map.of());
		// Javalin sets the path parameters through a Kotlin-internal setter.
		Method setPathParamMap = Context.class.getMethod("setPathParamMap$javalin", Map.class);
		setPathParamMap.invoke(ctx, Map.of(QueryField.ID, id, QueryField.ID.toLowerCase(), id));
		ctx.attribute(Attribute.REQUEST_BODY, "{}");
		ctx.attribute(Attribute.USER_TENANTS_READ_SET, Set.of());
		ctx.attribute(Attribute.USER_TENANTS_WRITE_SET, Set.of());
		return ctx;
	}

	private static Object defaultValue(final Class<?> type) {
		if (type == boolean.class)
			return false;
		if (type == int.class)
			return 0;
		if (type == long.class)
			return 0L;
		return null;
	}

	/**
	 * Copies the id only. The real mapper (JMapper) generates classes and needs
	 * {@code --add-opens} on JDK 21; the mapping is irrelevant for the order.
	 */
	protected static class CopyingObjectMapper extends ObjectMapper {

		@Override
		public <S, T> T map(final Class<T> targetType, final S source) {
			try {
				T target = targetType.getDeclaredConstructor().newInstance();
				if (source instanceof BasicJpa && target instanceof BasicJpa)
					((BasicJpa) target).setId(((BasicJpa) source).getId());
				if (source instanceof BasicJson && target instanceof BasicJson)
					((BasicJson) target).setId(((BasicJson) source).getId());
				if (source instanceof BasicJpa && target instanceof BasicJson)
					((BasicJson) target).setId(((BasicJpa) source).getId());
				if (source instanceof BasicJson && target instanceof BasicJpa)
					((BasicJpa) target).setId(((BasicJson) source).getId());
				return target;
			} catch (ReflectiveOperationException e) {
				throw new IllegalArgumentException(e);
			}
		}
	}

	protected class RecordingExecutor extends AbstractExecutorService {

		@Override
		public void execute(final Runnable command) {
			events.add("submit");
		}

		@Override
		public void shutdown() {
		}

		@Override
		public List<Runnable> shutdownNow() {
			return List.of();
		}

		@Override
		public boolean isShutdown() {
			return false;
		}

		@Override
		public boolean isTerminated() {
			return false;
		}

		@Override
		public boolean awaitTermination(final long timeout, final TimeUnit unit) {
			return true;
		}
	}

	private class FakeDao implements CoreDao<FakeJpa, FakeManager> {

		@Override
		public TenantData getTenantData() {
			return null;
		}

		@Override
		public DaoTransactionManager<FakeManager> getTransactionManager() {
			return ctx -> {
				events.add("begin");
				FakeManager manager = new FakeManager();
				return new DaoTransaction<>() {

					@Override
					public void end() {
						events.add("end");
						if (endThrows)
							throw new IllegalStateException("commit failed");
					}

					@Override
					public void rollback() {
						events.add("rollback");
						if (rollbackThrows)
							throw new IllegalStateException("rollback failed");
					}

					@Override
					public FakeManager getManager() {
						return manager;
					}
				};
			};
		}

		@Override
		public FakeJpa create(final FakeManager manager, final FakeJpa mappedJpa, final Set<Long> tenantIds) {
			events.add("create");
			if (daoFailure != null)
				throw daoFailure;
			mappedJpa.setId(1L);
			manager.pending.add(mappedJpa);
			return mappedJpa;
		}

		@Override
		public FakeJpa getById(final FakeManager manager, final Long id, final Set<Long> tenantIds) {
			events.add("getById");
			if (rowMissing)
				return null;
			FakeJpa jpa = new FakeJpa();
			jpa.setId(id);
			return jpa;
		}

		@Override
		public ListJson<FakeJpa> getList(final FakeManager manager, final Long offset, final Long size,
				final String selectClause, final String joinClause, final String whereClause, final ParamMap params,
				final String orderByClause, final Set<Long> tenantIds) {
			events.add("getList");
			if (daoFailure != null)
				throw daoFailure;
			return new ListJson<>();
		}

		@Override
		public void delete(final FakeManager manager, final Long id, final Set<Long> tenantIds) {
			events.add("delete");
		}

		@Override
		public boolean isWritable(final FakeManager manager, final Long id, final Set<Long> tenantIds) {
			events.add("isWritable");
			return true;
		}

		@Override
		public FakeJpa update(final FakeManager manager, final FakeJpa mappedJpa, final Set<Long> tenantIds) {
			events.add("update");
			manager.pending.add(mappedJpa);
			return mappedJpa;
		}
	}
}
