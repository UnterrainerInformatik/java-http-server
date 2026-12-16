package info.unterrainer.commons.httpserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import info.unterrainer.commons.httpserver.exceptions.GracefulCancelationException;

/**
 * Pins when the asynchronous post-write hooks of a {@link GenericHandlerGroup}
 * are handed to the executor relative to the commit of the write's
 * transaction. A fake transaction records {@code end()} and a fake executor
 * records every submission into the same event list, so the order is checked
 * deterministically without a database.
 */
public class PostWriteHookOrderTests extends HandlerGroupTestBase {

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
}
