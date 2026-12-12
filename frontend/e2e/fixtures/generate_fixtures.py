"""Regenerate the documents uploaded by the Playwright end-to-end suite.

Run with the RAG service virtual environment, which provides PyMuPDF,
python-docx and python-pptx:

    rag-service/.venv/Scripts/python.exe frontend/e2e/fixtures/generate_fixtures.py
"""

from pathlib import Path

import pymupdf
from docx import Document
from pptx import Presentation

FIXTURES = Path(__file__).resolve().parent

PDF_LINES = [
    ("第一章 进程与线程", 16),
    ("进程是程序的一次执行过程，是操作系统进行资源分配和调度的基本单位。", 12),
    ("每个进程都拥有独立的地址空间，进程之间通过进程间通信交换数据。", 12),
    ("线程是进程内的一条执行流，是 CPU 调度的基本单位。", 12),
    ("同一进程中的线程共享地址空间和已打开的文件，线程切换的开销小于进程切换。", 12),
]

PDF_SECOND_PAGE = [
    ("进程状态与死锁", 16),
    ("进程在就绪、运行和阻塞三种基本状态之间转换，转换由调度程序和事件驱动。", 12),
    ("死锁是指多个进程相互等待对方释放资源而无法继续执行的状态。", 12),
]

DOCX_PARAGRAPHS = [
    ("排序算法", "Heading 1"),
    ("快速排序的平均时间复杂度为 O(n log n)，最坏情况下退化为 O(n^2)。", None),
    ("归并排序是稳定的排序算法，时间复杂度恒为 O(n log n)，但需要额外的辅助空间。", None),
    ("堆排序利用完全二叉树维护堆性质，空间复杂度为 O(1)，但不稳定。", None),
]

PPTX_SLIDES = [
    ("传输层概述", ["TCP 是面向连接的可靠传输协议，通过三次握手建立连接。", "UDP 是无连接的传输协议，不保证可靠交付。"]),
    ("连接释放", ["TCP 通过四次挥手释放连接，主动关闭方会进入 TIME_WAIT 状态。"]),
]

BROKEN_PDF = b"%PDF-1.4\nthis file intentionally has no valid pdf body\n"


def write_pdf(path: Path) -> None:
    document = pymupdf.open()
    for lines in (PDF_LINES, PDF_SECOND_PAGE):
        page = document.new_page()
        offset = 80
        for text, size in lines:
            page.insert_text((72, offset), text, fontname="china-s", fontsize=size)
            offset += size * 2
    document.save(path)
    document.close()


def write_docx(path: Path) -> None:
    document = Document()
    for text, style in DOCX_PARAGRAPHS:
        if style:
            document.add_heading(text, level=1)
        else:
            document.add_paragraph(text)
    document.save(path)


def write_pptx(path: Path) -> None:
    presentation = Presentation()
    for title, bullets in PPTX_SLIDES:
        slide = presentation.slides.add_slide(presentation.slide_layouts[1])
        slide.shapes.title.text = title
        body = slide.placeholders[1].text_frame
        body.text = bullets[0]
        for bullet in bullets[1:]:
            body.add_paragraph().text = bullet
    presentation.save(path)


def main() -> None:
    FIXTURES.mkdir(parents=True, exist_ok=True)
    write_pdf(FIXTURES / "操作系统-进程与线程.pdf")
    write_docx(FIXTURES / "数据结构-排序算法.docx")
    write_pptx(FIXTURES / "计算机网络-传输层.pptx")
    (FIXTURES / "broken.pdf").write_bytes(BROKEN_PDF)
    (FIXTURES / "not-a-document.txt").write_text("仅用于验证不支持的文件类型。\n", encoding="utf-8")
    (FIXTURES / "fake.pdf").write_text("这不是真正的 PDF 文件。\n", encoding="utf-8")
    print(f"fixtures written to {FIXTURES}")


if __name__ == "__main__":
    main()
