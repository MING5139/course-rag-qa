from html.parser import HTMLParser
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest


DEMO_PATH = Path(__file__).with_name('课程智能答疑 Demo（暖石书卷版）.html')
HTML = DEMO_PATH.read_text(encoding='utf-8')


class StaticHTMLParser(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids = []

    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        if 'id' in values:
            self.ids.append(values['id'])


class DemoDocumentTest(unittest.TestCase):
    def test_required_document_structure(self):
        self.assertIn('<meta name="viewport" content="width=device-width, initial-scale=1">', HTML)
        self.assertIn('<html lang="zh-CN">', HTML)
        self.assertIn('id="login-view"', HTML)
        self.assertIn('id="app-view"', HTML)
        self.assertIn('id="chat-messages"', HTML)
        self.assertIn('id="question-input"', HTML)
        self.assertIn('演示数据', HTML)

    def test_static_ids_are_unique(self):
        parser = StaticHTMLParser()
        parser.feed(HTML)
        duplicates = {value for value in parser.ids if parser.ids.count(value) > 1}
        self.assertEqual(set(), duplicates)

    def test_all_buttons_have_an_action_or_submit_role(self):
        buttons = re.findall(r'<button\b[^>]*>', HTML)
        self.assertGreater(len(buttons), 20)
        dead_buttons = [tag for tag in buttons if 'data-action=' not in tag and 'type="submit"' not in tag]
        self.assertEqual([], dead_buttons)

    def test_all_declared_actions_have_handlers(self):
        actions = set(re.findall(r'data-action="([^"]+)"', HTML))
        handlers = set(re.findall(r"action === '([^']+)'", HTML))
        self.assertEqual(set(), actions - handlers)

    def test_core_demo_flows_are_present(self):
        for term in ['new-course-form', 'upload-form', 'simulateDocumentReady', 'sendQuestion', 'openCitation', 'renderHistory', 'renderFeedback', 'role-switch']:
            with self.subTest(term=term):
                self.assertIn(term, HTML)

    def test_mock_answers_respect_course_boundaries(self):
        self.assertIn('function mockAnswer(question, courseId)', HTML)
        self.assertIn('mockAnswer(clean, session.courseId)', HTML)
        self.assertIn("if (courseId === 'ds')", HTML)
        self.assertIn('当前课程还没有可用资料', HTML)

    def test_single_file_has_no_remote_runtime_dependency(self):
        self.assertIsNone(re.search(r'(?:src|href)=["\']https?://', HTML))
        self.assertNotIn('fetch(', HTML)
        self.assertNotIn('XMLHttpRequest', HTML)

    def test_chat_uses_internal_scroll_without_sticky_occlusion(self):
        self.assertIn('overflow-y: auto', HTML)
        self.assertIn('.composer-wrap { flex: 0 0 auto;', HTML)
        self.assertNotIn('.composer-wrap { position: sticky', HTML)
        self.assertIn("navigate(state.role === 'teacher' ? 'teacher/courses' : 'student/courses')", HTML)

    def test_course_codes_are_removed_from_data_and_ui(self):
        self.assertNotRegex(HTML, r'\bCS\d{3}\b')
        self.assertNotIn('course.code', HTML)
        self.assertNotIn('code:', HTML)

    def test_inline_javascript_syntax(self):
        scripts = re.findall(r'<script>(.*?)</script>', HTML, flags=re.DOTALL)
        self.assertEqual(1, len(scripts))
        node = shutil.which('node')
        self.assertIsNotNone(node, 'Node.js is required for JavaScript syntax validation')
        with tempfile.TemporaryDirectory() as temp_dir:
            script_path = Path(temp_dir) / 'demo-inline.js'
            script_path.write_text(scripts[0], encoding='utf-8')
            result = subprocess.run([node, '--check', str(script_path)], capture_output=True, text=True, encoding='utf-8', timeout=20)
        self.assertEqual(0, result.returncode, result.stderr)


if __name__ == '__main__':
    unittest.main(verbosity=2)
