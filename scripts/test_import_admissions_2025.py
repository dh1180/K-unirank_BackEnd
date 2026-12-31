"""Local CLI tests. Does not invoke psql or require credentials."""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


BASE = Path(__file__).resolve().parent
FIXTURES = BASE / "fixtures" / "admissions-2025"
SAMPLE = (FIXTURES / "sample.tsv").read_text(encoding="utf-8")
HEADER, FIRST, *_ = SAMPLE.splitlines()


def run(folder, *args):
    return subprocess.run([sys.executable, str(BASE / "import_admissions_2025.py"),
                           "--input-dir", str(folder), *args], capture_output=True, encoding="utf-8")


class ImportTests(unittest.TestCase):
    def test_rehearsal_is_insert_only_and_never_advances_ids(self):
        result = run(FIXTURES, "--expected-rows", "4", "--expected-schools", "2", "--expected-metrics", "5")
        self.assertEqual(result.returncode, 0, result.stderr)
        sql = result.stdout
        self.assertIn("BEGIN ISOLATION LEVEL SERIALIZABLE;", sql)
        self.assertIn("pg_try_advisory_xact_lock", sql)
        self.assertIn("COPY pg_temp.incoming FROM STDIN;", sql)
        self.assertIn("2025 data already exists", sql)
        self.assertEqual(sql.count("INSERT INTO public."), 4)
        self.assertNotRegex(sql, r"(?i)\b(nextval|setval|update|delete|truncate|grant|revoke)\b")
        self.assertTrue(sql.endswith("ROLLBACK;\n"))

    def test_explicit_commit_uses_existing_sequences(self):
        result = run(FIXTURES, "--commit")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(result.stdout.endswith("\nCOMMIT;\n"))
        self.assertEqual(result.stdout.count("nextval(pg_get_serial_sequence("), 4)
        self.assertNotIn("setval(", result.stdout)

    def test_invalid_calls_emit_no_partial_sql(self):
        for args in (("--comm",), ("--expected-rows", "3"), ("--commit", "--expected-schools", "3"),
                     ("--expected-metrics", "4")):
            result = run(FIXTURES, *args)
            self.assertNotEqual(result.returncode, 0)
            self.assertEqual(result.stdout, "")

    def test_bad_second_file_fails_before_any_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / "a.tsv").write_bytes((HEADER + "\n" + FIRST + "\n").encode())
            for old, new in (
                ("경영 학과", "경영학과"), ("2.33", "0.99"), ("2.33", "10"), ("2.33", "true"),
                ("2.33", "NaN"), ("2.33", "1.123456"), ("2.33", '2.33,"STUDENT_GRADE_70_CUT":1'),
                ("923.5", "0"), ("등급", "점"), ("3.5\t35", "3.5555\t35"),
                ("https://www.adiga.kr", "https://www.adiga.kr.evil.invalid"),
                ("https://www.adiga.kr", "http://www.adiga.kr"), ("SUSI", "unknown"),
                ("검증가상대학교", "다른이름"), ("2025학년도 테스트 1쪽", ""),
            ):
                with self.subTest(new=new):
                    second = FIRST if old == "경영 학과" else FIRST.replace("경영 학과", "신규학과")
                    second = second.replace(old, new)
                    (folder / "b.tsv").write_bytes((HEADER + "\n" + second + "\n").encode())
                    result = run(folder, "--commit")
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn("b.tsv:2", result.stderr)
                    self.assertEqual(result.stdout, "")

    def test_university_host_exceptions_are_exact(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "sample.tsv"
            for host, valid in (("portal.jnue.kr", True), ("portal.jnue.kr.invalid", False),
                                ("other.jnue.kr", False), ("portal.jnue.kr@other.kr", False),
                                ("admissions.handong.edu", True), ("admissions.handong.edu.invalid", False),
                                ("other.handong.edu", False), ("admissions.handong.edu@other.edu", False),
                                ("ipsi.dongguk.edu", True), ("ipsi.dongguk.edu.invalid", False),
                                ("other.dongguk.edu", False), ("ipsi.dongguk.edu@other.edu", False)):
                with self.subTest(host=host):
                    path.write_text(SAMPLE.replace("sample.ac.kr", host), encoding="utf-8")
                    result = run(tmp)
                    self.assertEqual(result.returncode == 0, valid, result.stderr)
                    if not valid:
                        self.assertEqual(result.stdout, "")

    def test_copy_text_escapes_backslashes_and_preserves_blank_fields(self):
        with tempfile.TemporaryDirectory() as tmp:
            sample = SAMPLE.replace("안전학과", r"테스트'\N\.")
            (Path(tmp) / "a.tsv").write_bytes(sample.encode())
            result = run(tmp)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn(r"테스트'\\N\\.", result.stdout)
            self.assertIn("\t가군\t\\N\t\\N\t\\N\tUNIVERSITY\t", result.stdout)
            self.assertEqual(result.stdout.count("\n\\.\n"), 1)


if __name__ == "__main__":
    unittest.main()
