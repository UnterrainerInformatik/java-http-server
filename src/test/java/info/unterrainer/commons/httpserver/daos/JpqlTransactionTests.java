package info.unterrainer.commons.httpserver.daos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;

public class JpqlTransactionTests {

	private final RuntimeException failure = new IllegalStateException("original");
	private EntityManager em;
	private EntityTransaction tx;

	@BeforeEach
	public void beforeEach() {
		em = mock(EntityManager.class);
		tx = mock(EntityTransaction.class);
		when(em.getTransaction()).thenReturn(tx);
		when(em.isOpen()).thenReturn(true);
	}

	@Test
	public void rollbackRollsBackAndThenClosesWithoutFlushing() {
		when(tx.isActive()).thenReturn(true);

		new JpqlTransaction(em).rollback();

		InOrder order = inOrder(tx, em);
		order.verify(tx).rollback();
		order.verify(em).close();
		verify(em, never()).flush();
		verify(tx, never()).commit();
	}

	@Test
	public void rollbackClosesWhenRollingBackFails() {
		when(tx.isActive()).thenReturn(true);
		doThrow(failure).when(tx).rollback();

		assertThatThrownBy(() -> new JpqlTransaction(em).rollback()).isSameAs(failure);

		verify(em).close();
	}

	@Test
	public void theEntityManagerIsClosedWhenTheTransactionCannotBeStarted() {
		RuntimeException closeFailure = new IllegalStateException("close failed");
		EntityManagerFactory emf = mock(EntityManagerFactory.class);
		when(emf.createEntityManager()).thenReturn(em);
		doThrow(failure).when(tx).begin();
		doThrow(closeFailure).when(em).close();

		Throwable t = catchThrowable(() -> new JpqlTransactionManager(emf, null).beginTransaction(null));

		assertThat(t).isSameAs(failure);
		assertThat(t.getSuppressed()).containsExactly(closeFailure);
		verify(em).close();
	}

	@Test
	public void anImplementationWithoutRollbackSaysSo() {
		DaoTransaction<Object> transaction = new DaoTransaction<>() {

			@Override
			public void end() {
			}

			@Override
			public Object getManager() {
				return null;
			}
		};

		assertThatThrownBy(transaction::rollback).isInstanceOf(UnsupportedOperationException.class);
	}
}
