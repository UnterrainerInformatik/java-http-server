package info.unterrainer.commons.httpserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.junit.jupiter.api.Test;

import info.unterrainer.commons.httpserver.daos.CoreDao;
import info.unterrainer.commons.httpserver.daos.DaoTransaction;
import info.unterrainer.commons.httpserver.daos.DaoTransactionManager;
import info.unterrainer.commons.httpserver.daos.ParamMap;
import info.unterrainer.commons.httpserver.daos.TenantData;
import info.unterrainer.commons.httpserver.enums.Attribute;
import info.unterrainer.commons.httpserver.enums.Endpoint;
import info.unterrainer.commons.httpserver.enums.QueryField;
import info.unterrainer.commons.httpserver.exceptions.GracefulCancelationException;
import info.unterrainer.commons.httpserver.jsons.ListJson;
import info.unterrainer.commons.rdbutils.entities.BasicJpa;
import info.unterrainer.commons.serialization.jsonmapper.JsonMapper;
import info.unterrainer.commons.serialization.jsons.BasicJson;
import info.unterrainer.commons.serialization.objectmapper.ObjectMapper;
import io.javalin.core.security.Role;
import io.javalin.http.Context;

/**
 * Pins when the asynchronous post-write hooks of a {@link GenericHandlerGroup}
 * are handed to the executor relative to the commit of the write's
 * transaction. A fake transaction records {@code end()} and a fake executor
 * records every submission into the same event list, so the order is checked
 * deterministically without a database.
 */
public class PostWriteHookOrderTests {

	public static class TestJpa extends BasicJpa {
	}

	public static class TestJson extends BasicJson {
	}

	/** The fake "entity manager": records that were written but not committed yet. */
	static class FakeManager {
		final List<TestJpa> pending = new ArrayList<>();
	}

	private final List<String> events = Collections.synchronizedList(new ArrayList<>());
	private boolean endThrows;
	private HandlerExtensions<TestJpa, TestJson, FakeManager> extensions;
	private GenericHandlerGroup<TestJpa, TestJson, FakeManager> group;

	@BeforeEach
	public void beforeEach() {
		events.clear();
		endThrows = false;
		extensions = new HandlerExtensions<>();
		group = new GenericHandlerGroup<>(new FakeDao(), TestJpa.class, TestJson.class, JsonMapper.create(),
				new CopyingObjectMapper(), "tests", List.of(Endpoint.ALL), List.of(), extensions, List.of(),
				new LinkedHashMap<Endpoint, Role[]>(), new RecordingExecutor());
	}

	@Test
	public void asyncPostInsertHookIsSubmittedAfterTheCommit() throws Exception {
		extensions.postInsertAsync().add((asyncCtx, receivedJson, mappedJpa, createdJpa, response) -> {
		});
		extensions.postInsertSync().add((ctx, em, receivedJson, mappedJpa, createdJpa, response) -> {
			events.add("sync");
			return response;
		});

		invoke("create", context());

		assertThat(events).containsExactly("begin", "create", "sync", "end", "submit");
	}

	@Test
	public void asyncPostModifyHookIsSubmittedAfterTheCommit() throws Exception {
		extensions.postModifyAsync().add((asyncCtx, id, receivedJson, readJpa, mappedJpa, persistedJpa, response) -> {
		});
		extensions.postModifySync().add((ctx, em, id, receivedJson, readJpa, mappedJpa, persistedJpa, response) -> {
			events.add("sync");
			return response;
		});

		invoke("fullUpdate", context());

		assertThat(events).containsExactly("begin", "getById", "update", "sync", "end", "submit");
	}

	@Test
	public void asyncPostDeleteHookIsSubmittedAfterTheCommit() throws Exception {
		extensions.postDeleteAsync().add((asyncCtx, id, deletedJpa) -> {
		});
		extensions.postDeleteSync().add((ctx, em, id, deletedJpa) -> {
			events.add("sync");
			return true;
		});

		invoke("delete", context());

		assertThat(events).containsExactly("begin", "getById", "isWritable", "delete", "sync", "end", "submit");
	}

	@Test
	public void noAsyncPostModifyHookWhenTheCommitFails() {
		endThrows = true;
		extensions.postModifyAsync().add((asyncCtx, id, receivedJson, readJpa, mappedJpa, persistedJpa, response) -> {
		});

		assertThatThrownBy(() -> invoke("fullUpdate", context())).isInstanceOf(IllegalStateException.class);

		assertThat(events).contains("end").doesNotContain("submit");
	}

	@Test
	public void noAsyncPostInsertHookWhenTheCommitFails() {
		endThrows = true;
		extensions.postInsertAsync().add((asyncCtx, receivedJson, mappedJpa, createdJpa, response) -> {
		});

		assertThatThrownBy(() -> invoke("create", context())).isInstanceOf(IllegalStateException.class);

		assertThat(events).contains("end").doesNotContain("submit");
	}

	@Test
	public void noAsyncPostDeleteHookWhenTheCommitFails() {
		endThrows = true;
		extensions.postDeleteAsync().add((asyncCtx, id, deletedJpa) -> {
		});

		assertThatThrownBy(() -> invoke("delete", context())).isInstanceOf(IllegalStateException.class);

		assertThat(events).contains("end").doesNotContain("submit");
	}

	@Test
	public void asyncPostModifyHookRunsAfterTheCommitOfACancelledPut() {
		extensions.postModifyAsync().add((asyncCtx, id, receivedJson, readJpa, mappedJpa, persistedJpa, response) -> {
		});
		extensions.postModifySync().add((ctx, em, id, receivedJson, readJpa, mappedJpa, persistedJpa, response) -> {
			events.add("sync-cancel");
			return null;
		});

		assertThatThrownBy(() -> invoke("fullUpdate", context())).isInstanceOf(GracefulCancelationException.class);

		assertThat(events).containsExactly("begin", "getById", "update", "sync-cancel", "end", "submit");
	}

	@Test
	public void syncPostInsertHookSeesTheRecordThroughTheHandedEntityManager() throws Exception {
		List<Boolean> seen = new ArrayList<>();
		extensions.postInsertSync().add((ctx, em, receivedJson, mappedJpa, createdJpa, response) -> {
			seen.add(em.pending.contains(createdJpa));
			return response;
		});

		invoke("create", context());

		assertThat(seen).containsExactly(true);
	}

	private void invoke(final String handler, final Context ctx) throws Exception {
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

	private Context context() throws Exception {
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
		setPathParamMap.invoke(ctx, Map.of(QueryField.ID, "1", QueryField.ID.toLowerCase(), "1"));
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
	private static class CopyingObjectMapper extends ObjectMapper {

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

	private class RecordingExecutor extends AbstractExecutorService {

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

	private class FakeDao implements CoreDao<TestJpa, FakeManager> {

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
					public FakeManager getManager() {
						return manager;
					}
				};
			};
		}

		@Override
		public TestJpa create(final FakeManager manager, final TestJpa mappedJpa, final Set<Long> tenantIds) {
			events.add("create");
			mappedJpa.setId(1L);
			manager.pending.add(mappedJpa);
			return mappedJpa;
		}

		@Override
		public TestJpa getById(final FakeManager manager, final Long id, final Set<Long> tenantIds) {
			events.add("getById");
			TestJpa jpa = new TestJpa();
			jpa.setId(id);
			return jpa;
		}

		@Override
		public ListJson<TestJpa> getList(final FakeManager manager, final Long offset, final Long size,
				final String selectClause, final String joinClause, final String whereClause, final ParamMap params,
				final String orderByClause, final Set<Long> tenantIds) {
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
		public TestJpa update(final FakeManager manager, final TestJpa mappedJpa, final Set<Long> tenantIds) {
			events.add("update");
			manager.pending.add(mappedJpa);
			return mappedJpa;
		}
	}
}
