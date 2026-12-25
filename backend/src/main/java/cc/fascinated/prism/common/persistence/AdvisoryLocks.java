package cc.fascinated.prism.common.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Transaction-scoped Postgres advisory locks, taken without waiting. Every method joins the current transaction, so a lock
 * lasts until that transaction ends and is released by Postgres when its connection dies. Keys are strings and map to the
 * same 64-bit lock number in every caller, so two callers that use one key contend with each other.
 */
@Component
public class AdvisoryLocks {

	private final JdbcTemplate jdbcTemplate;

	/**
	 * Creates the locks over the application's database.
	 *
	 * @param jdbcTemplate runs the lock statements on the connection of the current transaction
	 */
	public AdvisoryLocks(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * Takes the lock for the rest of the current transaction. It never waits: a key held elsewhere returns {@code false}
	 * at once, so the caller can skip the work instead of queuing behind it.
	 *
	 * @param key the lock's identity
	 * @return whether the lock was taken; {@code false} when another transaction holds it
	 */
	public boolean tryLock(String key) {
		Boolean taken = jdbcTemplate.queryForObject("SELECT pg_try_advisory_xact_lock(hashtextextended(CAST(? AS text), 0))",
			Boolean.class, key);
		return Boolean.TRUE.equals(taken);
	}

	/**
	 * Confirms that the current transaction's connection is still open and usable, which is what keeps any lock it took.
	 * Work that must not outlive its lock calls this before each step that changes shared state. It throws when the
	 * connection is gone or the transaction has failed, and then the caller's changes are rolled back.
	 */
	public void confirmHeld() {
		jdbcTemplate.queryForObject("SELECT 1", Integer.class);
	}
}
