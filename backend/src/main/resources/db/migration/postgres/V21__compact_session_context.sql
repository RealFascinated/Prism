-- The session's security context is now stored as 17 bytes instead of a Java-serialised object graph, so existing
-- sessions cannot be read any more: every user signs in once more. The attributes go with their sessions.
DELETE FROM spring_session;
