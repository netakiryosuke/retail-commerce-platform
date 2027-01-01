import contextlib
import runpy
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parent.parents[5]
WRITER = runpy.run_path(str(ROOT / "services/product-master/replica-heartbeat-writer/heartbeat_writer.py"))
advance, run = WRITER["advance"], WRITER["run"]
HeartbeatRejected = WRITER["HeartbeatRejected"]


class TransactionFixture:
    def __init__(self, count=1, execute_error=None, commit_error=None):
        self.count = count
        self.execute_error = execute_error
        self.commit_error = commit_error
        self.calls = []
        self.commits = 0
        self.rollbacks = 0

    def execute(self, statement, parameters):
        self.calls.append((statement, parameters))
        if self.execute_error:
            raise self.execute_error
        return self.count

    def commit(self):
        if self.commit_error:
            raise self.commit_error
        self.commits += 1

    @contextlib.contextmanager
    def transaction(self):
        try:
            yield self
        except BaseException:
            self.rollbacks += 1
            raise


class ClockFixture:
    def __init__(self, stop_after, oversleeps=()):
        self.time = 0
        self.waits = []
        self.stop_after = stop_after
        self.oversleeps = iter(oversleeps)

    def clock(self):
        return self.time

    def is_set(self):
        return len(self.waits) >= self.stop_after

    def wait(self, timeout):
        self.waits.append(timeout)
        self.time += timeout + next(self.oversleeps, 0)
        return self.is_set()


class HeartbeatWriterTest(unittest.TestCase):
    def test_exactly_one_row_commits_fixed_stream(self):
        """固定streamの1行更新だけをcommitする"""
        transaction = TransactionFixture()
        advance(transaction.transaction)
        self.assertEqual([(WRITER["ADVANCE_SQL"], ("product_master_public_v1",))], transaction.calls)
        self.assertEqual(1, transaction.commits)
        self.assertEqual(0, transaction.rollbacks)

    def test_rejected_counts_never_commit(self):
        """0行又は想定外の複数行は失敗しcommitしない"""
        for count in (0, 2, True):
            with self.subTest(count=count):
                transaction = TransactionFixture(count=count)
                clock = ClockFixture(3)
                with self.assertRaises(HeartbeatRejected):
                    run(transaction.transaction, clock, clock.clock)
                self.assertEqual([], clock.waits)
                self.assertEqual(0, transaction.commits)
                self.assertEqual(1, transaction.rollbacks)
                self.assertEqual(1, len(transaction.calls))

    def test_database_or_commit_error_stops(self):
        """SQL異常とcommit不明は成功扱いせずループも停止する"""
        for failure in ("execute", "commit"):
            with self.subTest(failure=failure):
                error = RuntimeError(failure)
                transaction = TransactionFixture(execute_error=error if failure == "execute" else None,
                                                 commit_error=error if failure == "commit" else None)
                clock = ClockFixture(3)
                with self.assertRaises(RuntimeError):
                    run(transaction.transaction, clock, clock.clock)
                self.assertEqual(1, len(transaction.calls))
                self.assertEqual(0, transaction.commits)
                self.assertEqual(0, len(clock.waits))

    def test_suppressed_transaction_failure_still_rejected(self):
        """adapterが例外を握り潰しても成功に変えない"""
        transaction = TransactionFixture(count=0)

        @contextlib.contextmanager
        def suppressing_transaction():
            try:
                yield transaction
            except HeartbeatRejected:
                pass

        with self.assertRaises(HeartbeatRejected):
            advance(suppressing_transaction)
        self.assertEqual(0, transaction.commits)

    def test_start_cadence_and_no_catch_up_burst(self):
        """5秒開始間隔を維持し、処理超過分は連続実行しない"""
        clock = ClockFixture(4)
        starts = []
        durations = iter((1, 7, 0, 0))

        @contextlib.contextmanager
        def transaction_factory():
            starts.append(clock.clock())
            transaction = TransactionFixture()
            yield transaction
            clock.time += next(durations)

        run(transaction_factory, clock, clock.clock)
        self.assertEqual([0, 5, 15, 20], starts)
        self.assertEqual([4, 3, 5, 5], clock.waits)

    def test_oversleep_does_not_shorten_next_start_interval(self):
        """待機の超過後も実更新開始時刻から5秒以上空ける"""
        clock = ClockFixture(4, oversleeps=(4.9,))
        starts = []

        @contextlib.contextmanager
        def transaction_factory():
            starts.append(clock.clock())
            yield TransactionFixture()

        run(transaction_factory, clock, clock.clock)
        self.assertEqual(4, len(starts))
        for actual, expected in zip(starts, [0, 9.9, 14.9, 19.9]):
            self.assertAlmostEqual(expected, actual)
        for wait in clock.waits:
            self.assertAlmostEqual(5, wait)

    def test_stop_before_start_runs_nothing(self):
        """停止要求済みなら更新を開始しない"""
        transaction = TransactionFixture()
        clock = ClockFixture(0)
        run(transaction.transaction, clock, clock.clock)
        self.assertEqual([], transaction.calls)


if __name__ == "__main__":
    unittest.main()
