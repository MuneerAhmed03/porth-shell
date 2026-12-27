package com.porth.shell

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseManagerInstrumentedTest {
    private lateinit var manager: DatabaseManager

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("porth.db")
        manager = DatabaseManager(context)
        manager.query(
            """
            CREATE TABLE typed_values (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                label TEXT,
                whole INTEGER,
                amount REAL,
                visible INTEGER,
                optional TEXT
            )
            """.trimIndent(),
            null,
            "exec"
        )
    }

    @After
    fun tearDown() {
        manager.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("porth.db")
    }

    @Test
    fun queryRoundTripsPrimitiveParamTypes() {
        val insert = JSONObject(
            manager.query(
                "INSERT INTO typed_values (label, whole, amount, visible, optional) VALUES (?, ?, ?, ?, ?)",
                """["espresso", 42, 12.5, true, null]""",
                "insert"
            )
        )
        assertEquals(1, insert.getInt("changes"))

        val rows = JSONArray(
            manager.query(
                "SELECT label, whole, amount, visible, optional FROM typed_values WHERE optional IS ?",
                "[null]",
                "all"
            )
        )
        assertEquals(1, rows.length())

        val row = rows.getJSONObject(0)
        assertEquals("espresso", row.getString("label"))
        assertEquals(42L, row.getLong("whole"))
        assertEquals(12.5, row.getDouble("amount"), 0.0)
        assertEquals(1L, row.getLong("visible"))
        assertTrue(row.isNull("optional"))
    }

    @Test
    fun queryBindsNumericAndNullParamsWithSqliteTypes() {
        val rows = JSONArray(
            manager.query(
                """
                SELECT
                    typeof(?) AS int_type,
                    typeof(?) AS real_type,
                    typeof(?) AS bool_type,
                    typeof(?) AS null_type,
                    typeof(?) AS text_type
                """.trimIndent(),
                """[7, 3.25, false, null, "seven"]""",
                "all"
            )
        )
        val row = rows.getJSONObject(0)

        assertEquals("integer", row.getString("int_type"))
        assertEquals("real", row.getString("real_type"))
        assertEquals("integer", row.getString("bool_type"))
        assertEquals("null", row.getString("null_type"))
        assertEquals("text", row.getString("text_type"))
    }

    @Test
    fun queryRawKeepsDrizzleRowShapesWithTypedParams() {
        val run = JSONObject(
            manager.queryRaw(
                "INSERT INTO typed_values (label, whole, amount, visible, optional) VALUES (?, ?, ?, ?, ?)",
                """["raw", 9, 1.5, false, null]""",
                "run"
            )
        )
        assertEquals(0, run.getJSONArray("rows").length())

        val allRows = JSONObject(
            manager.queryRaw(
                "SELECT label, whole, amount, visible, optional FROM typed_values WHERE label = ?",
                """["raw"]""",
                "all"
            )
        ).getJSONArray("rows")
        assertEquals(1, allRows.length())
        val allRow = allRows.getJSONArray(0)
        assertEquals("raw", allRow.getString(0))
        assertEquals(9L, allRow.getLong(1))
        assertEquals(1.5, allRow.getDouble(2), 0.0)
        assertEquals(0L, allRow.getLong(3))
        assertTrue(allRow.isNull(4))

        val getRow = JSONObject(
            manager.queryRaw(
                "SELECT typeof(whole), typeof(amount), typeof(visible), typeof(optional) FROM typed_values WHERE label = ?",
                """["raw"]""",
                "get"
            )
        ).getJSONArray("rows")
        assertEquals("integer", getRow.getString(0))
        assertEquals("real", getRow.getString(1))
        assertEquals("integer", getRow.getString(2))
        assertEquals("null", getRow.getString(3))
    }

    @Test
    fun runReturnsChanges() {
        manager.query(
            "INSERT INTO typed_values (label, whole, amount, visible, optional) VALUES (?, ?, ?, ?, ?)",
            """["a", 1, 1.0, false, null]""",
            "insert"
        )
        val update = JSONObject(
            manager.query(
                "UPDATE typed_values SET amount = ? WHERE label = ?",
                """[2.5, "a"]""",
                "run"
            )
        )
        assertEquals(1, update.getInt("changes"))
        assertEquals(0, update.getLong("lastInsertRowid"))

        val delete = JSONObject(
            manager.query(
                "DELETE FROM typed_values WHERE label = ?",
                """["a"]""",
                "run"
            )
        )
        assertEquals(1, delete.getInt("changes"))
    }

    @Test
    fun insertReturnsLastInsertRowid() {
        val first = JSONObject(
            manager.query(
                "INSERT INTO typed_values (label) VALUES (?)",
                """["one"]""",
                "insert"
            )
        )
        assertEquals(1, first.getInt("changes"))
        assertEquals(1L, first.getLong("lastInsertRowid"))

        val second = JSONObject(
            manager.query(
                "INSERT INTO typed_values (label) VALUES (?)",
                """["two"]""",
                "insert"
            )
        )
        assertEquals(2L, second.getLong("lastInsertRowid"))
    }

    @Test
    fun allHandlesCteReads() {
        val cte = JSONArray(
            manager.query(
                "WITH cte AS (SELECT 1 AS n) SELECT n FROM cte",
                null,
                "all"
            )
        )
        assertEquals(1L, cte.getJSONObject(0).getLong("n"))
    }

    @Test
    fun allHandlesMultilineSelect() {
        val multiline = JSONArray(
            manager.query(
                "SELECT\n1 AS n",
                null,
                "all"
            )
        )
        assertEquals(1L, multiline.getJSONObject(0).getLong("n"))
    }

    @Test
    fun allHandlesInsertReturning() {
        val returning = JSONArray(
            manager.query(
                "INSERT INTO typed_values (label) VALUES (?) RETURNING id, label",
                """["ret"]""",
                "all"
            )
        )
        assertEquals(1, returning.length())
        assertEquals("ret", returning.getJSONObject(0).getString("label"))
    }

    @Test
    fun queryRawRunHandlesCteWrite() {
        manager.query(
            "INSERT INTO typed_values (label, amount) VALUES (?, ?)",
            """["cte-src", 1.0]""",
            "insert"
        )

        manager.queryRaw(
            """
            WITH target AS (SELECT id FROM typed_values WHERE label = ?)
            UPDATE typed_values SET amount = 9.9 WHERE id IN (SELECT id FROM target)
            """.trimIndent(),
            """["cte-src"]""",
            "run"
        )

        val rows = JSONArray(
            manager.query(
                "SELECT amount FROM typed_values WHERE label = ?",
                """["cte-src"]""",
                "all"
            )
        )
        assertEquals(9.9, rows.getJSONObject(0).getDouble("amount"), 0.0)
    }

    @Test
    fun queryRawRunHandlesDdl() {
        manager.queryRaw("CREATE TABLE raw_ddl_check (id INTEGER)", null, "run")
        val check = JSONArray(
            manager.query(
                "SELECT name FROM sqlite_master WHERE name = 'raw_ddl_check'",
                null,
                "all"
            )
        )
        assertEquals(1, check.length())
    }

    @Test
    fun insertCountsMultipleRows() {
        val insert = JSONObject(
            manager.query(
                "INSERT INTO typed_values (label) VALUES (?), (?)",
                """["m1", "m2"]""",
                "insert"
            )
        )
        assertEquals(2, insert.getInt("changes"))
    }

    @Test
    fun insertIgnoreReturnsZeroChangesAndRowid() {
        manager.query(
            "CREATE TABLE uniq_check (id INTEGER PRIMARY KEY AUTOINCREMENT, label TEXT UNIQUE)",
            null,
            "exec"
        )
        manager.query("INSERT INTO uniq_check (label) VALUES (?)", """["dup"]""", "insert")
        val ignored = JSONObject(
            manager.query("INSERT OR IGNORE INTO uniq_check (label) VALUES (?)", """["dup"]""", "insert")
        )
        assertEquals(0, ignored.getInt("changes"))
        assertEquals(0, ignored.getLong("lastInsertRowid"))
    }

    @Test
    fun execRunsDdlAndReturnsEmptyChanges() {
        val create = JSONObject(manager.query("CREATE TABLE ddl_check (id INTEGER)", null, "exec"))
        assertEquals(0, create.getInt("changes"))
        manager.query("DROP TABLE ddl_check", null, "exec")
    }

    @Test
    fun unknownModeReturnsErrorPayload() {
        val error = JSONObject(manager.query("SELECT 1", null, "bogus")).getString("error")
        assertTrue(error.contains("Unknown query mode"))
    }

    @Test
    fun unknownRawMethodReturnsErrorPayload() {
        val error = JSONObject(manager.queryRaw("SELECT 1", null, "bogus")).getString("error")
        assertTrue(error.contains("Unknown Drizzle method"))
    }

    @Test
    fun unsupportedArrayOrObjectParamsReturnErrorPayload() {
        val objectError = JSONObject(manager.query("SELECT ?", "[{}]", "all")).getString("error")
        assertTrue(objectError.contains("Unsupported SQL parameter type at index 0"))

        val arrayError = JSONObject(manager.query("SELECT ?", "[[1]]", "all")).getString("error")
        assertTrue(arrayError.contains("Unsupported SQL parameter type at index 0"))
    }

    @Test
    fun transactionsPreserveTypedValuesAndEnforceReferences() {
        manager.query("CREATE TABLE child(parent INTEGER REFERENCES typed_values(id))", null, "exec")
        val failure = JSONObject(manager.query("INSERT INTO child VALUES (9)", null, "insert"))
        assertEquals("CONSTRAINT", failure.getString("code"))
        manager.query("BEGIN IMMEDIATE", null, "exec")
        val params = """[{"integer":"9223372036854775807"},{"blob":"AP8="}]"""
        manager.query("INSERT INTO typed_values(id,optional) VALUES (?,?)", params, "insert")
        val row = JSONArray(manager.query("SELECT id, optional FROM typed_values", null, "all")).getJSONObject(0)
        assertEquals("9223372036854775807", row.getJSONObject("id").getString("integer"))
        assertEquals("AP8=", row.getJSONObject("optional").getString("blob"))
        manager.resetTransaction()
        assertEquals("[]", manager.query("SELECT * FROM typed_values", null, "all"))
    }

    @Test
    fun batchReturnsRowsAndRollsBackAsAUnit() {
        val insert = JSONObject().put("sql", "INSERT INTO typed_values(id) VALUES (7)")
        val read = JSONObject().put("sql", "SELECT id FROM typed_values").put("method", "get")
        val failed = manager.batch(JSONArray().put(insert).put(insert))
        assertEquals("CONSTRAINT", JSONObject(failed).getString("code"))
        assertEquals("[]", manager.query("SELECT * FROM typed_values", null, "all"))
        val rows = JSONArray(manager.batch(JSONArray().put(insert).put(read)))
        assertEquals(7, rows.getJSONObject(1).getJSONArray("rows").getInt(0))
        manager.resetTransaction()
        assertEquals(1, JSONArray(manager.query("SELECT id FROM typed_values", null, "all")).length())
    }

    @Test
    fun batchDoesNotAllowAnEarlyCommit() {
        val batch = JSONArray("""[{"sql":"INSERT INTO typed_values(id) VALUES (8)"},{"sql":"COMMIT"}]""")
        assertEquals("INVALID_PARAMETER", JSONObject(manager.batch(batch)).getString("code"))
        assertEquals("[]", manager.query("SELECT id FROM typed_values", null, "all"))
    }

    @Test
    fun navigationRejectsLateStatementsAndKeepsCommittedBatch() {
        val session = DatabaseSession(manager)
        val insert = "INSERT INTO typed_values(label) VALUES ('accepted')"
        manager.batch(JSONArray().put(JSONObject().put("sql", insert)))
        session.query("BEGIN IMMEDIATE", null, "exec", false, "old")
        session.query(insert, null, "exec", false, "old")
        session.reset()
        val late = session.query(insert, null, "exec", false, "old")
        assertEquals("CLOSED", JSONObject(late).getString("code"))
        session.query("begin ", null, "run", true, "new")
        session.reset("old")
        session.query(insert, null, "run", true, "new")
        session.query("commit", null, "run", true, "new")
        assertEquals(2, JSONArray(manager.query("SELECT * FROM typed_values", null, "all")).length())
    }
}
