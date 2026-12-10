package cc.fascinated.prism.identity.auth.config;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;

/**
 * Wraps the JDBC session store so a request only writes the session row when its last activity is older than the
 * touch interval. Spring Session otherwise issues an {@code UPDATE} of the same row for every request, which
 * serialises the concurrent requests of one browser tab on that row's lock. Idle expiry becomes accurate to the
 * interval, and writes caused by real changes (a new session, attributes, a rotated id) are unaffected.
 */
public class TouchThrottledSessionRepository implements FindByIndexNameSessionRepository<TouchThrottledSessionRepository.ThrottledSession> {

	private final FindByIndexNameSessionRepository<Session> delegate;
	private final Duration touchInterval;

	/**
	 * Wraps a session store.
	 *
	 * @param delegate the store that persists the sessions
	 * @param touchInterval how old the stored last activity must be before a request refreshes it
	 */
	@SuppressWarnings("unchecked")
	public TouchThrottledSessionRepository(FindByIndexNameSessionRepository<? extends Session> delegate,
		Duration touchInterval) {
		this.delegate = (FindByIndexNameSessionRepository<Session>) delegate;
		this.touchInterval = touchInterval;
	}

	@Override
	public ThrottledSession createSession() {
		return new ThrottledSession(delegate.createSession(), touchInterval);
	}

	@Override
	public void save(ThrottledSession session) {
		delegate.save(session.delegate);
	}

	@Override
	public ThrottledSession findById(String id) {
		Session session = delegate.findById(id);
		return session == null ? null : new ThrottledSession(session, touchInterval);
	}

	@Override
	public void deleteById(String id) {
		delegate.deleteById(id);
	}

	@Override
	public Map<String, ThrottledSession> findByIndexNameAndIndexValue(String indexName, String indexValue) {
		Map<String, ThrottledSession> sessions = new HashMap<>();
		delegate.findByIndexNameAndIndexValue(indexName, indexValue)
			.forEach((id, session) -> sessions.put(id, new ThrottledSession(session, touchInterval)));
		return sessions;
	}

	/**
	 * A session that ignores last-activity updates until the stored value is older than the touch interval.
	 */
	public static final class ThrottledSession implements Session {

		private final Session delegate;
		private final Duration touchInterval;

		private ThrottledSession(Session delegate, Duration touchInterval) {
			this.delegate = delegate;
			this.touchInterval = touchInterval;
		}

		@Override
		public String getId() {
			return delegate.getId();
		}

		@Override
		public String changeSessionId() {
			return delegate.changeSessionId();
		}

		@Override
		public <T> T getAttribute(String attributeName) {
			return delegate.getAttribute(attributeName);
		}

		@Override
		public Set<String> getAttributeNames() {
			return delegate.getAttributeNames();
		}

		@Override
		public void setAttribute(String attributeName, Object attributeValue) {
			delegate.setAttribute(attributeName, attributeValue);
		}

		@Override
		public void removeAttribute(String attributeName) {
			delegate.removeAttribute(attributeName);
		}

		@Override
		public Instant getCreationTime() {
			return delegate.getCreationTime();
		}

		@Override
		public void setLastAccessedTime(Instant lastAccessedTime) {
			if (!lastAccessedTime.isBefore(delegate.getLastAccessedTime().plus(touchInterval))) {
				delegate.setLastAccessedTime(lastAccessedTime);
			}
		}

		@Override
		public Instant getLastAccessedTime() {
			return delegate.getLastAccessedTime();
		}

		@Override
		public void setMaxInactiveInterval(Duration interval) {
			delegate.setMaxInactiveInterval(interval);
		}

		@Override
		public Duration getMaxInactiveInterval() {
			return delegate.getMaxInactiveInterval();
		}

		@Override
		public boolean isExpired() {
			return delegate.isExpired();
		}
	}
}
