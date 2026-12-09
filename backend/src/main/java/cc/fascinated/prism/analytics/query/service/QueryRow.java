package cc.fascinated.prism.analytics.query.service;

/**
 * One result row of a query, whichever database answered it, so the response is shaped in one place.
 */
public interface QueryRow {

	String getString(String column);

	long getLong(String column);

	double getDouble(String column);

	boolean hasValue(String column);
}
