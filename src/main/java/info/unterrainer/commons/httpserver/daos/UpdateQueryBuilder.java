package info.unterrainer.commons.httpserver.daos;

import java.util.function.Function;

import jakarta.persistence.EntityManager;

import info.unterrainer.commons.httpserver.exceptions.ForbiddenException;
import info.unterrainer.commons.rdbutils.Transactions;
import info.unterrainer.commons.rdbutils.entities.BasicJpa;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class UpdateQueryBuilder<P extends BasicJpa>
		extends BasicQueryEntityManagerBuilder<P, P, UpdateQueryBuilder<P>> {

	@Getter
	protected final BasicJpqlDao<P> dao;
	protected final P entity;

	protected <V> V withEntityManager(final Function<EntityManager, V> func) {
		if (entityManager == null)
			return Transactions.withNewTransactionReturning(dao.emf, em -> func.apply(em));
		return func.apply(entityManager);
	}

	/**
	 * Update the given entity.
	 * <p>
	 * The permission-check uses the write-tenants. On a tenant-scoped table they
	 * have to be set, or an {@link IllegalStateException} is thrown. An entity
	 * that isn't writable for them results in a {@link ForbiddenException}.
	 *
	 * @return the entity after the update
	 */
	public P execute() {
		return withEntityManager(em -> dao.coreDao.update(em, entity, writeTenantIds));
	}
}
