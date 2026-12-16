package info.unterrainer.commons.httpserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import info.unterrainer.commons.httpserver.daos.JpqlCoreDao;
import info.unterrainer.commons.httpserver.enums.Attribute;
import info.unterrainer.commons.httpserver.enums.Endpoint;
import info.unterrainer.commons.httpserver.exceptions.NotFoundException;
import info.unterrainer.commons.httpserver.scripts.jpas.TestJpa;
import info.unterrainer.commons.serialization.jsonmapper.JsonMapper;
import io.javalin.core.security.Role;
import io.javalin.http.Context;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

/**
 * Runs the handlers against Hibernate, H2 and a c3p0 pool of 3 connections, to
 * show that failed requests really return their connection. A leak shows as a
 * thread that waits for a connection forever, hence the timeouts.
 */
public class HandlerConnectionPoolTests extends HandlerGroupTestBase {

	private static final int MORE_THAN_THE_POOL_HAS = 5;
	private static final Duration TIMEOUT = Duration.ofSeconds(20);

	private EntityManagerFactory emf;
	private HandlerExtensions<TestJpa, TestJson, EntityManager> jpaExtensions;
	private GenericHandlerGroup<TestJpa, TestJson, EntityManager> jpaGroup;

	@BeforeEach
	public void createGroup() {
		emf = Persistence.createEntityManagerFactory("h2-small-pool");
		jpaExtensions = new HandlerExtensions<>();
		jpaGroup = new GenericHandlerGroup<>(new JpqlCoreDao<>(emf, TestJpa.class), TestJpa.class, TestJson.class,
				JsonMapper.create(), new CopyingObjectMapper(), "tests", List.of(Endpoint.ALL), List.of(),
				jpaExtensions, List.of(), new LinkedHashMap<Endpoint, Role[]>(), new RecordingExecutor());
	}

	@AfterEach
	public void closeFactory() {
		emf.close();
	}

	@Test
	public void aValidRequestSucceedsAfterManyGetsOfMissingIds() {
		Assertions.assertTimeoutPreemptively(TIMEOUT, () -> {
			for (int i = 0; i < MORE_THAN_THE_POOL_HAS; i++)
				assertThatThrownBy(() -> invoke(jpaGroup, "getEntry", context("99")))
						.isInstanceOf(NotFoundException.class);

			assertThat(createdId()).isNotNull();
		});
	}

	@Test
	public void aValidRequestSucceedsAfterManyPutsOnMissingIds() {
		Assertions.assertTimeoutPreemptively(TIMEOUT, () -> {
			for (int i = 0; i < MORE_THAN_THE_POOL_HAS; i++)
				assertThatThrownBy(() -> invoke(jpaGroup, "fullUpdate", context("99")))
						.isInstanceOf(NotFoundException.class);

			assertThat(createdId()).isNotNull();
		});
	}

	@Test
	public void aRecordIsNotCommittedWhenItsPostInsertHookThrows() {
		jpaExtensions.postInsertSync().add((ctx, em, receivedJson, mappedJpa, createdJpa, response) -> {
			throw new IllegalStateException("hook failed");
		});

		Assertions.assertTimeoutPreemptively(TIMEOUT, () -> {
			for (int i = 0; i < MORE_THAN_THE_POOL_HAS; i++)
				assertThatThrownBy(() -> invoke(jpaGroup, "create", context())).hasMessage("hook failed");

			assertThat(rowCount()).isZero();
		});
	}

	@Test
	public void aRowWrittenByAFailingGetHookIsNotCommitted() {
		Assertions.assertTimeoutPreemptively(TIMEOUT, () -> {
			Long id = createdId();
			jpaExtensions.postGetSingleSync().add((ctx, em, receivedId, readJpa, response) -> {
				em.persist(new TestJpa());
				throw new IllegalStateException("hook failed");
			});

			assertThatThrownBy(() -> invoke(jpaGroup, "getEntry", context(id.toString()))).hasMessage("hook failed");

			assertThat(rowCount()).isEqualTo(1);
		});
	}

	private Long createdId() throws Exception {
		Context ctx = context();
		invoke(jpaGroup, "create", ctx);
		TestJson json = ctx.attribute(Attribute.RESPONSE_OBJECT);
		return json.getId();
	}

	private long rowCount() {
		EntityManager em = emf.createEntityManager();
		try {
			return em.createQuery("SELECT COUNT(o.id) FROM TestJpa o", Long.class).getSingleResult();
		} finally {
			em.close();
		}
	}
}
