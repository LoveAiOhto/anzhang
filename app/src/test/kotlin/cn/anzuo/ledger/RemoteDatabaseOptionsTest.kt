package cn.anzuo.ledger

import cn.anzuo.ledger.RemoteDatabase.Options
import cn.anzuo.ledger.RemoteDatabase.Type.MYSQL
import cn.anzuo.ledger.RemoteDatabase.Type.POSTGRESQL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteDatabaseOptionsTest {
    @Test
    fun acceptsPostgresHostAndPortWithoutTls() {
        val options = Options.fromConnection(POSTGRESQL, "db.example.com:5432", "ledger_user")
        assertFalse(options.tls)
        assertEquals("anzuo", options.database)
        assertEquals("db.example.com:5432/anzuo", options.connectionAddress())

        val explicit = Options.fromConnection(POSTGRESQL, "db.example.com:5432/anzuo?sslmode=disable", "ledger_user")
        assertEquals(options, explicit)
    }

    @Test
    fun keepsTlsWhenEditingASavedSecurePostgresAddress() {
        val saved = Options(POSTGRESQL, "db.example.com", 5432, "anzuo", "ledger_user", tls = true)
        val address = saved.connectionAddress()
        assertEquals("db.example.com:5432/anzuo?sslmode=verify-full", address)
        assertEquals(saved, Options.fromConnection(POSTGRESQL, address, saved.username))
    }

    @Test
    fun keepsMysqlTlsDefaultAndAcceptsExplicitDisable() {
        val tls = Options.fromConnection(MYSQL, "db.example.com:3306/anzuo", "ledger_user")
        assertTrue(tls.tls)
        assertEquals("db.example.com:3306/anzuo", tls.connectionAddress())

        val direct = Options.fromConnection(MYSQL, "db.example.com:3306/anzuo?sslMode=DISABLED", "ledger_user")
        assertFalse(direct.tls)
        assertEquals("db.example.com:3306/anzuo?sslMode=DISABLED", direct.connectionAddress())
    }
}
