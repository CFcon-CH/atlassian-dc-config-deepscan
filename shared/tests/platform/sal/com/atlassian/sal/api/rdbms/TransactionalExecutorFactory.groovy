package com.atlassian.sal.api.rdbms

interface TransactionalExecutorFactory {
    TransactionalExecutor createReadOnly()
}