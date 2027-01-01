import sys
import unittest
from pathlib import Path
from unittest.mock import Mock, call

WRITER = Path(__file__).resolve().parents[4] / "replica-heartbeat-writer"
sys.path.insert(0, str(WRITER))

from heartbeat_transaction import HeartbeatConnectionError, transaction
from heartbeat_writer import ADVANCE_SQL, STREAM, HeartbeatRejected, advance


class HeartbeatTransactionTest(unittest.TestCase):
    def setUp(self):
        self.connection = Mock()
        self.connection.autocommit = False
        self.cursor = Mock()
        self.cursor_context = Mock()
        self.cursor_context.__enter__ = Mock(return_value=self.cursor)
        self.cursor_context.__exit__ = Mock(return_value=False)
        self.connection.cursor.return_value = self.cursor_context
        self.cursor.fetchmany.return_value = [(1, "timestamp")]
        self.open_connection = Mock(return_value=self.connection)

    def advance(self):
        advance(lambda: transaction(self.open_connection))

    def test_fixed_update_is_bound_and_committed_once(self):
        """固定SQLとstreamをバインドし、1行だけコミットする。"""
        self.advance()
        self.open_connection.assert_called_once_with()
        self.cursor.execute.assert_called_once_with(ADVANCE_SQL, (STREAM,))
        self.cursor.fetchmany.assert_called_once_with(2)
        self.cursor_context.__exit__.assert_called_once()
        self.assertEqual(self.connection.method_calls, [call.cursor(), call.commit(), call.close()])

    def test_missing_or_multiple_rows_are_rolled_back(self):
        """0行または複数行の更新はロールバックする。"""
        for rows in ([], [(1,), (2,)]):
            with self.subTest(rows=rows):
                self.connection.reset_mock()
                self.cursor.fetchmany.return_value = rows
                with self.assertRaises(HeartbeatRejected):
                    self.advance()
                self.assertEqual(self.connection.method_calls, [call.cursor(), call.rollback(), call.close()])

    def test_open_failure_does_not_disclose_secret(self):
        """接続失敗時に秘密を含む例外を出さない。"""
        self.open_connection.side_effect = RuntimeError("synthetic-secret")
        with self.assertRaisesRegex(HeartbeatConnectionError, "^Heartbeat connection failed$") as result:
            self.advance()
        self.assertTrue(result.exception.__suppress_context__)
        self.connection.close.assert_not_called()

    def test_autocommit_connection_is_rejected_before_statement(self):
        """自動コミット接続をSQL実行前に拒否する。"""
        self.connection.autocommit = True
        with self.assertRaisesRegex(HeartbeatConnectionError, "^Heartbeat autocommit rejected$"):
            self.advance()
        self.connection.cursor.assert_not_called()
        self.connection.commit.assert_not_called()
        self.connection.close.assert_called_once_with()

    def test_statement_failure_rolls_back_and_hides_secret(self):
        """SQL失敗時にロールバックし、生例外を隠す。"""
        self.cursor.execute.side_effect = RuntimeError("synthetic-secret")
        with self.assertRaisesRegex(HeartbeatConnectionError, "^Heartbeat statement failed$") as result:
            self.advance()
        self.assertTrue(result.exception.__suppress_context__)
        self.connection.commit.assert_not_called()
        self.connection.rollback.assert_called_once_with()
        self.connection.close.assert_called_once_with()

    def test_commit_unknown_rolls_back_and_closes(self):
        """コミット結果不明時にロールバックして接続を閉じる。"""
        self.connection.commit.side_effect = RuntimeError("synthetic-secret")
        with self.assertRaisesRegex(HeartbeatConnectionError, "^Heartbeat commit outcome unknown$") as result:
            self.advance()
        self.assertTrue(result.exception.__suppress_context__)
        self.assertEqual(self.connection.method_calls, [call.cursor(), call.commit(), call.rollback(), call.close()])

    def test_rollback_failure_still_closes(self):
        """ロールバック失敗時も接続を閉じる。"""
        self.cursor.fetchmany.return_value = []
        self.connection.rollback.side_effect = RuntimeError("synthetic-secret")
        with self.assertRaisesRegex(HeartbeatConnectionError, "^Heartbeat rollback failed$"):
            self.advance()
        self.connection.close.assert_called_once_with()

    def test_close_failure_is_not_success(self):
        """接続終了失敗を成功扱いしない。"""
        self.connection.close.side_effect = RuntimeError("synthetic-secret")
        with self.assertRaisesRegex(HeartbeatConnectionError, "^Heartbeat close failed$"):
            self.advance()
        self.connection.commit.assert_called_once_with()

    def test_arbitrary_sql_or_stream_is_rejected(self):
        """任意SQLと固定外streamを拒否する。"""
        for statement, parameters in (("SELECT 1", (STREAM,)), (ADVANCE_SQL, ("other",))):
            with self.subTest(statement=statement):
                with self.assertRaisesRegex(HeartbeatConnectionError, "^Heartbeat statement rejected$"):
                    with transaction(self.open_connection) as current:
                        current.execute(statement, parameters)
        self.connection.cursor.assert_not_called()
        self.connection.commit.assert_not_called()


if __name__ == "__main__":
    unittest.main()
