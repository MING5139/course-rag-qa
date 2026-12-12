import os
import sys
import types
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

try:
    import psycopg  # noqa: F401
except ImportError:  # 单元测试只校验库名规则，不需要真实驱动
    sys.modules['psycopg'] = types.ModuleType('psycopg')

import e2e_database


class TargetDatabaseTest(unittest.TestCase):
    def setUp(self):
        self.original = os.environ.pop('E2E_DB_NAME', None)

    def tearDown(self):
        if self.original is None:
            os.environ.pop('E2E_DB_NAME', None)
        else:
            os.environ['E2E_DB_NAME'] = self.original

    def test_default_database_is_used_when_unset(self):
        self.assertEqual(e2e_database.target_database(), 'course_rag_qa_e2e')

    def test_accepts_name_with_e2e_suffix(self):
        os.environ['E2E_DB_NAME'] = 'course_rag_qa_ci_e2e'
        self.assertEqual(e2e_database.target_database(), 'course_rag_qa_ci_e2e')

    def test_rejects_database_without_e2e_suffix(self):
        os.environ['E2E_DB_NAME'] = 'course_rag_qa'
        with self.assertRaises(SystemExit) as context:
            e2e_database.target_database()
        self.assertIn('_e2e', str(context.exception))

    def test_rejects_illegal_identifier(self):
        os.environ['E2E_DB_NAME'] = 'course_rag_qa_e2e; DROP DATABASE postgres'
        with self.assertRaises(SystemExit):
            e2e_database.target_database()


if __name__ == '__main__':
    unittest.main()
