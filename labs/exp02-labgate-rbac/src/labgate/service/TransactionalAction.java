package labgate.service;

import labgate.db.SqlWork;

@FunctionalInterface
public interface TransactionalAction<T> extends SqlWork<T> {}
