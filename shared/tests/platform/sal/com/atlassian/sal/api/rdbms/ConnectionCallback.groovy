package com.atlassian.sal.api.rdbms

import java.sql.Connection

interface ConnectionCallback<A> {
    A execute(Connection connection)
}