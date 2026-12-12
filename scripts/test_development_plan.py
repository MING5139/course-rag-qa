from pathlib import Path
import re
import unittest
from urllib.parse import unquote


PROJECT_ROOT = Path(__file__).resolve().parents[1]
PLAN_PATH = PROJECT_ROOT / 'docs' / 'DEVELOPMENT_PLAN.md'
PLAN = PLAN_PATH.read_text(encoding='utf-8')


class DevelopmentPlanTest(unittest.TestCase):
    def test_required_sections_are_present(self):
        required_sections = [
            '## 1. 计划目标',
            '## 2. 当前基线与差距',
            '## 3. 范围与优先级',
            '## 4. 里程碑总览',
            '## 5. 分阶段任务与验收',
            '## 6. 测试与提交策略',
            '## 7. 需求追踪矩阵',
            '## 8. 风险与应对',
            '## 9. MVP 最终发布检查单',
            '## 10. 下一步执行顺序',
        ]
        for section in required_sections:
            with self.subTest(section=section):
                self.assertIn(section, PLAN)

    def test_all_delivery_milestones_have_estimates_and_acceptance(self):
        for milestone in range(1, 8):
            with self.subTest(milestone=milestone):
                self.assertRegex(PLAN, rf'\| M{milestone} [^|]+\|[^|]+\| \d+ 人日 \|')
                self.assertIn(f'### M{milestone}：', PLAN)
        self.assertIn('**41 人日**', PLAN)
        self.assertIn('质量门槛', PLAN)
        self.assertIn('不少于 24 题', PLAN)

    def test_source_links_resolve_to_existing_project_files(self):
        links = re.findall(r'\[[^\]]+\]\((<[^>]+>|[^)\s]+)\)', PLAN)
        self.assertGreaterEqual(len(links), 3)
        for link in links:
            target = link[1:-1] if link.startswith('<') else link
            target = unquote(target.split('#', maxsplit=1)[0])
            if not target or '://' in target:
                continue
            with self.subTest(target=target):
                self.assertTrue((PLAN_PATH.parent / target).resolve().is_file())

    def test_core_product_rules_and_demo_boundaries_are_tracked(self):
        required_content = [
            '课程隔离',
            '答案可溯源',
            '无依据拒答',
            'PENDING/PARSING/READY/FAILED',
            '不得沿用模拟登录、模拟上传和预设答案',
            'PDF、DOCX、PPTX',
            'Playwright',
            'Git commit',
        ]
        for content in required_content:
            with self.subTest(content=content):
                self.assertIn(content, PLAN)

    def test_verification_commands_cover_all_applications(self):
        for command in ['mvn test', 'pnpm test', 'pnpm build', 'pytest', 'ruff check app tests']:
            with self.subTest(command=command):
                self.assertIn(command, PLAN)
    def test_m2_is_complete_without_claiming_real_indexing(self):
        self.assertIn('### M2：课程与资料业务闭环', PLAN)
        self.assertIn('（6 人日）', PLAN)
        self.assertIn('M2 契约假实现', PLAN)
        m2_section = PLAN.split('### M2：', maxsplit=1)[1].split('### M3：', maxsplit=1)[0]
        self.assertNotIn('- [ ]', m2_section)
        self.assertIn('**状态：已完成**', m2_section)
    def test_m3_is_complete_with_real_indexing_and_explicit_test_vector_boundary(self):
        m3_section = PLAN.split('### M3：', maxsplit=1)[1].split('### M4：', maxsplit=1)[0]
        self.assertIn('**状态：已完成', m3_section)
        self.assertIn('processingVersion', m3_section)
        self.assertIn('V1__create_document_chunks.sql', m3_section)
        self.assertIn('重建无重复', m3_section)
        self.assertIn('删除后最近邻检索为空', m3_section)
        self.assertIn('未以哈希向量冒充', m3_section)
        self.assertNotIn('- [ ]', m3_section)
    def test_m4_is_complete_with_grounded_real_model_acceptance(self):
        m4_section = PLAN.split('### M4：', maxsplit=1)[1].split('### M5：', maxsplit=1)[0]
        self.assertIn('**状态：已完成', m4_section)
        self.assertIn('READY 资料白名单', m4_section)
        self.assertIn('glm-5.4', m4_section)
        self.assertIn('引用 JSONB 快照', m4_section)
        self.assertIn('联调数据已清理', m4_section)
        self.assertNotIn('- [ ]', m4_section)
    def test_m5_is_complete_with_real_feedback_acceptance(self):
        m5_section = PLAN.split('### M5：', maxsplit=1)[1].split('### M6：', maxsplit=1)[0]
        self.assertIn('**状态：已完成', m5_section)
        self.assertIn('answer_feedback', m5_section)
        self.assertIn('重复提交更新同一消息反馈', m5_section)
        self.assertIn('GET /api/feedback', m5_section)
        self.assertIn('UP 创建、DOWN 更新、历史恢复', m5_section)
        self.assertIn('临时课程、资料、会话和反馈已清理', m5_section)
        self.assertNotIn('- [ ]', m5_section)

    def test_m6_is_complete_with_hardening_e2e_and_evaluation(self):
        m6_section = PLAN.split('### M6：', maxsplit=1)[1].split('### M7：', maxsplit=1)[0]
        self.assertIn('**状态：已完成', m6_section)
        self.assertIn('Playwright', m6_section)
        self.assertIn('evaluation-20261212T065903Z.json', m6_section)
        self.assertIn('直接回答人工正确率 12/12', m6_section)
        self.assertIn('资料不足拒答率 4/4', m6_section)
        self.assertNotIn('- [ ]', m6_section)


if __name__ == '__main__':
    unittest.main(verbosity=2)
