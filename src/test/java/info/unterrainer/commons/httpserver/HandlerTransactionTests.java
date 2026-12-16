package info.unterrainer.commons.httpserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.Test;

import info.unterrainer.commons.httpserver.enums.Attribute;
import info.unterrainer.commons.httpserver.exceptions.BadRequestException;
import info.unterrainer.commons.httpserver.exceptions.GracefulCancelationException;
import info.unterrainer.commons.httpserver.exceptions.NotFoundException;
import io.javalin.http.Context;

/**
 * Pins that every transaction a {@link GenericHandlerGroup} begins is finished
 * exactly once: committed on success, rolled back when the request fails.
 */
public class HandlerTransactionTests extends HandlerGroupTestBase {

	private final RuntimeException failure = new IllegalArgumentException("original");

	// GET single

	@Test
	public void getSingleCommitsOnce() throws Exception {
		invoke("getEntry", context());

		assertThat(events).containsExactly("begin", "getById", "end");
	}

	@Test
	public void getSingleRollsBackOnAMissingId() {
		rowMissing = true;

		assertThatThrownBy(() -> invoke("getEntry", context())).isInstanceOf(NotFoundException.class);

		assertThat(events).containsExactly("begin", "getById", "rollback");
	}

	@Test
	public void getSingleLeavesNoTransactionOpenOnANonNumericId() {
		assertThatThrownBy(() -> invoke("getEntry", context("abc"))).isInstanceOf(BadRequestException.class);

		assertNothingLeftOpenOrCommitted();
	}

	@Test
	public void getSingleRollsBackWhenAHookThrows() {
		extensions.postGetSingleSync().add((ctx, em, id, readJpa, response) -> {
			throw failure;
		});

		assertThatThrownBy(() -> invoke("getEntry", context())).isSameAs(failure);

		assertThat(events).containsExactly("begin", "getById", "rollback");
	}

	@Test
	public void getSingleRollsBackWhenAHookCancels() {
		extensions.postGetSingleSync().add((ctx, em, id, readJpa, response) -> null);

		assertThatThrownBy(() -> invoke("getEntry", context())).isInstanceOf(GracefulCancelationException.class);

		assertThat(events).containsExactly("begin", "getById", "rollback");
	}

	@Test
	public void getSingleRollsBackOnAnError() {
		Error error = new NoClassDefFoundError("mapper");
		extensions.postGetSingleSync().add((ctx, em, id, readJpa, response) -> {
			throw error;
		});

		assertThatThrownBy(() -> invoke("getEntry", context())).hasRootCause(error);

		assertThat(events).containsExactly("begin", "getById", "rollback");
	}

	@Test
	public void getSingleDoesNotRollBackAfterAFailedCommit() {
		endThrows = true;

		assertThatThrownBy(() -> invoke("getEntry", context())).hasMessage("commit failed");

		assertThat(events).containsExactly("begin", "getById", "end");
	}

	@Test
	public void aFailingRollbackDoesNotHideTheOriginalError() {
		rowMissing = true;
		rollbackThrows = true;

		Throwable t = catchThrowable(() -> invoke("getEntry", context()));

		assertThat(t).isInstanceOf(NotFoundException.class);
		assertThat(t.getSuppressed()).hasSize(1);
		assertThat(t.getSuppressed()[0]).hasMessage("rollback failed");
	}

	// GET list

	@Test
	public void getListCommitsOnce() throws Exception {
		invoke("getList", context());

		assertThat(events).containsExactly("begin", "getList", "end");
	}

	@Test
	public void getListRollsBackWhenTheDaoThrows() {
		daoFailure = failure;

		assertThatThrownBy(() -> invoke("getList", context())).isSameAs(failure);

		assertThat(events).containsExactly("begin", "getList", "rollback");
	}

	@Test
	public void getListRollsBackWhenAHookThrows() {
		extensions.postGetListSync().add((ctx, em, size, offset, readList, response) -> {
			throw failure;
		});

		assertThatThrownBy(() -> invoke("getList", context())).isSameAs(failure);

		assertThat(events).containsExactly("begin", "getList", "rollback");
	}

	@Test
	public void getListRollsBackWhenAHookCancels() {
		extensions.postGetListSync().add((ctx, em, size, offset, readList, response) -> null);

		assertThatThrownBy(() -> invoke("getList", context())).isInstanceOf(GracefulCancelationException.class);

		assertThat(events).containsExactly("begin", "getList", "rollback");
	}

	// POST

	@Test
	public void createRollsBackWhenAPreInsertHookThrows() {
		addAsyncPostInsertHook();
		extensions.preInsertSync().add((ctx, em, receivedJson, resultJpa) -> {
			throw failure;
		});

		assertThatThrownBy(() -> invoke("create", context())).isSameAs(failure);

		assertThat(events).containsExactly("begin", "rollback");
	}

	@Test
	public void createRollsBackWhenAPreInsertHookCancels() {
		addAsyncPostInsertHook();
		extensions.preInsertSync().add((ctx, em, receivedJson, resultJpa) -> null);

		assertThatThrownBy(() -> invoke("create", context())).isInstanceOf(GracefulCancelationException.class);

		assertThat(events).containsExactly("begin", "rollback");
	}

	@Test
	public void createRollsBackWhenTheDaoThrows() {
		addAsyncPostInsertHook();
		daoFailure = failure;

		assertThatThrownBy(() -> invoke("create", context())).isSameAs(failure);

		assertThat(events).containsExactly("begin", "create", "rollback");
	}

	@Test
	public void createRollsBackWhenAPostInsertHookThrows() {
		addAsyncPostInsertHook();
		extensions.postInsertSync().add((ctx, em, receivedJson, mappedJpa, createdJpa, response) -> {
			throw failure;
		});

		assertThatThrownBy(() -> invoke("create", context())).isSameAs(failure);

		assertThat(events).containsExactly("begin", "create", "rollback");
	}

	@Test
	public void createRollsBackWhenAPostInsertHookCancels() {
		addAsyncPostInsertHook();
		extensions.postInsertSync().add((ctx, em, receivedJson, mappedJpa, createdJpa, response) -> null);

		assertThatThrownBy(() -> invoke("create", context())).isInstanceOf(GracefulCancelationException.class);

		assertThat(events).containsExactly("begin", "create", "rollback");
	}

	@Test
	public void createDoesNotRollBackAfterAFailedCommit() {
		endThrows = true;

		assertThatThrownBy(() -> invoke("create", context())).hasMessage("commit failed");

		assertThat(events).containsExactly("begin", "create", "end");
	}

	@Test
	public void createBeginsNoTransactionForInvalidJson() throws Exception {
		Context ctx = context();
		ctx.attribute(Attribute.REQUEST_BODY, "{ not json");

		assertThatThrownBy(() -> invoke("create", ctx)).isInstanceOf(BadRequestException.class);

		assertThat(events).isEmpty();
	}

	// PUT

	@Test
	public void fullUpdateRollsBackOnAMissingId() {
		addAsyncPostModifyHook();
		rowMissing = true;

		assertThatThrownBy(() -> invoke("fullUpdate", context())).isInstanceOf(NotFoundException.class);

		assertThat(events).containsExactly("begin", "getById", "rollback");
	}

	@Test
	public void fullUpdateLeavesNoTransactionOpenOnANonNumericId() {
		addAsyncPostModifyHook();

		assertThatThrownBy(() -> invoke("fullUpdate", context("abc"))).isInstanceOf(BadRequestException.class);

		assertNothingLeftOpenOrCommitted();
	}

	private void addAsyncPostInsertHook() {
		extensions.postInsertAsync().add((asyncCtx, receivedJson, mappedJpa, createdJpa, response) -> {
		});
	}

	private void addAsyncPostModifyHook() {
		extensions.postModifyAsync().add((asyncCtx, id, receivedJson, readJpa, mappedJpa, persistedJpa, response) -> {
		});
	}

	private void assertNothingLeftOpenOrCommitted() {
		assertThat(events).doesNotContain("end", "submit");
		assertThat(events.stream().filter("rollback"::equals).count())
				.isEqualTo(events.stream().filter("begin"::equals).count());
	}
}
