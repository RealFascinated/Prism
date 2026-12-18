-- Waits for the inserts that were queued or running while the view was replaced, so the next statement reads every event the old view saw.
SYSTEM FLUSH ASYNC INSERT QUEUE
