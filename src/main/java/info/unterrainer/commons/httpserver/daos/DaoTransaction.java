package info.unterrainer.commons.httpserver.daos;

/**
 * A running transaction. Whoever begins one has to finish it exactly once, with
 * either {@link #end()} or {@link #rollback()}. Otherwise its connection is never
 * returned to the pool.
 */
public interface DaoTransaction<M> {

	/**
	 * Commits the transaction and releases its connection, also if the commit
	 * fails. Do not call {@link #rollback()} after it.
	 */
	void end();

	/**
	 * Discards everything written in the transaction and releases its connection.
	 * <p>
	 * Every implementation should override this. The default only exists to stay
	 * compatible with older ones; it throws, because it can neither discard the
	 * writes nor release the connection.
	 */
	default void rollback() {
		throw new UnsupportedOperationException(
				String.format("%s does not implement rollback(). Its connection is not released.", getClass().getName()));
	}

	M getManager();
}
