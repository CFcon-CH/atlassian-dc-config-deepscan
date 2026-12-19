package com.atlassian.sal.api.rdbms

interface TransactionalExecutor {
    <A> A execute(ConnectionCallback<A> callback)
}