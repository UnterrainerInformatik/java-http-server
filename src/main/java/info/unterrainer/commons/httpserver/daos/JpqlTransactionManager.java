package info.unterrainer.commons.httpserver.daos;

import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import io.javalin.http.Context;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class JpqlTransactionManager implements DaoTransactionManager<EntityManager> {

	protected final EntityManagerFactory emf;
	protected final Function<Context, EntityManagerFactory> entityManagerFactorySupplier;

	@Override
	public DaoTransaction<EntityManager> beginTransaction(final Context ctx) {
		EntityManagerFactory emf = this.emf;
		if (entityManagerFactorySupplier != null)
			emf = entityManagerFactorySupplier.apply(ctx);
		EntityManager em = emf.createEntityManager();
		try {
			if (!em.getTransaction().isActive())
				em.getTransaction().begin();
		} catch (Throwable t) {
			try {
				em.close();
			} catch (Throwable closeFailure) {
				t.addSuppressed(closeFailure);
			}
			throw t;
		}
		return new JpqlTransaction(em);
	}
}
