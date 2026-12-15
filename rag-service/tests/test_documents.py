import shutil
import subprocess
from pathlib import Path

import pymupdf
import pytest
from docx import Document
from pptx import Presentation
from pptx.util import Inches

from app import documents
from app.documents import (
    DocumentChunk,
    DocxParser,
    ExtractedSegment,
    PdfParser,
    PptxParser,
    SourceLocation,
    StructuredChunker,
    clean_text,
    extract_document,
)
from app.errors import (
    DocumentContentError,
    LegacyConversionFailedError,
    LegacyConverterUnavailableError,
    StorageFileUnreadableError,
)
from app.settings import Settings

OLE_HEADER = b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1" + b"legacy office content"


def test_pdf_parser_preserves_page_order_and_removes_repeated_edges(tmp_path: Path) -> None:
    path = tmp_path / "course.pdf"
    document = pymupdf.open()
    for page_number, body in enumerate(("Process basics", "Thread scheduling"), start=1):
        page = document.new_page()
        page.insert_text((72, 40), "Operating Systems Course")
        page.insert_text((72, 100), f"{body} on page {page_number}")
        page.insert_text((72, 800), "Internal teaching material")
    document.save(path)
    document.close()

    segments = PdfParser().parse(path)

    assert [segment.location.page_number for segment in segments] == [1, 2]
    assert "Process basics" in segments[0].text
    assert "Thread scheduling" in segments[1].text
    assert all("Operating Systems Course" not in segment.text for segment in segments)
    assert all("Internal teaching material" not in segment.text for segment in segments)


def test_docx_parser_preserves_heading_level_and_paragraph_number(tmp_path: Path) -> None:
    path = tmp_path / "course.docx"
    document = Document()
    document.add_heading("Chapter 1", level=1)
    document.add_paragraph("Process is a resource allocation unit.")
    document.add_heading("Section 1.1", level=2)
    document.add_paragraph("Threads share process resources.")
    document.save(path)

    segments = DocxParser().parse(path)

    assert [segment.text for segment in segments] == [
        "Chapter 1",
        "Process is a resource allocation unit.",
        "Section 1.1",
        "Threads share process resources.",
    ]
    assert segments[0].location.heading_level == 1
    assert segments[2].location.heading_level == 2
    assert segments[3].location.paragraph_start == 4
    assert segments[3].location.heading == "Section 1.1"


def test_pptx_parser_preserves_slide_number_and_text_order(tmp_path: Path) -> None:
    path = tmp_path / "course.pptx"
    presentation = Presentation()
    for title, body in (("Processes", "Address spaces"), ("Threads", "Shared memory")):
        slide = presentation.slides.add_slide(presentation.slide_layouts[1])
        slide.shapes.title.text = title
        slide.placeholders[1].text = body
    presentation.save(path)

    segments = PptxParser().parse(path)

    assert [segment.location.slide_number for segment in segments] == [1, 2]
    assert segments[0].text.splitlines() == ["Processes", "Address spaces"]
    assert segments[1].text.splitlines() == ["Threads", "Shared memory"]


def test_pptx_parser_keeps_shapes_that_inherit_their_position(tmp_path: Path) -> None:
    path = tmp_path / "course.pptx"
    presentation = Presentation()
    slide = presentation.slides.add_slide(presentation.slide_layouts[1])
    slide.shapes.title.text = "进程"
    slide.placeholders[1].text = "地址空间"
    page_number = slide.shapes.add_textbox(Inches(1), Inches(5), Inches(2), Inches(1))
    page_number.text_frame.text = "3"
    page_number._element.spPr.remove(page_number._element.spPr.xfrm)
    presentation.save(path)

    segments = PptxParser().parse(path)

    assert [segment.location.slide_number for segment in segments] == [1]
    assert segments[0].text.splitlines() == ["进程", "地址空间", "3"]


def test_unexpected_parser_failure_is_reported_as_invalid_content(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    path = tmp_path / "course.pdf"
    path.write_bytes(b"%PDF-1.7")

    class BrokenParser:
        def parse(self, _path: Path) -> list[ExtractedSegment]:
            raise TypeError("'<' not supported between instances of 'NoneType' and 'Emu'")

    monkeypatch.setattr(documents, "parser_for", lambda _path: BrokenParser())

    with pytest.raises(DocumentContentError, match="解析失败"):
        extract_document(path)


def _convert_with(converted: Path, commands: list[list[str]]):
    def run(command: list[str], **_kwargs) -> subprocess.CompletedProcess:
        commands.append(command)
        output_dir = Path(command[command.index("--outdir") + 1])
        source = Path(command[-1])
        shutil.copy(converted, output_dir / f"{source.stem}{converted.suffix}")
        return subprocess.CompletedProcess(command, 0, b"", b"")

    return run


def test_legacy_doc_is_converted_and_parsed_like_docx(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    converted = tmp_path / "converted.docx"
    document = Document()
    document.add_heading("第一章", level=1)
    document.add_paragraph("进程是资源分配的基本单位，内容长度满足分段要求。")
    document.save(converted)
    source = tmp_path / "course.doc"
    source.write_bytes(OLE_HEADER)
    commands: list[list[str]] = []
    monkeypatch.setattr(documents, "resolve_office_converter", lambda: "soffice")
    monkeypatch.setattr(documents, "get_settings", lambda: Settings())
    monkeypatch.setattr(documents.subprocess, "run", _convert_with(converted, commands))

    segments = extract_document(source)

    assert [segment.text for segment in segments] == [
        "第一章",
        "进程是资源分配的基本单位，内容长度满足分段要求。",
    ]
    assert segments[1].location.heading == "第一章"
    assert segments[1].location.heading_level == 1
    assert "--headless" in commands[0]
    assert any(argument.startswith("-env:UserInstallation=") for argument in commands[0])


def test_legacy_ppt_is_converted_and_parsed_like_pptx(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    converted = tmp_path / "converted.pptx"
    presentation = Presentation()
    for title, body in (("进程", "地址空间"), ("线程", "共享内存")):
        slide = presentation.slides.add_slide(presentation.slide_layouts[1])
        slide.shapes.title.text = title
        slide.placeholders[1].text = body
    presentation.save(converted)
    source = tmp_path / "course.ppt"
    source.write_bytes(OLE_HEADER)
    monkeypatch.setattr(documents, "resolve_office_converter", lambda: "soffice")
    monkeypatch.setattr(documents, "get_settings", lambda: Settings())
    monkeypatch.setattr(documents.subprocess, "run", _convert_with(converted, []))

    segments = extract_document(source)

    assert [segment.location.slide_number for segment in segments] == [1, 2]
    assert segments[0].text.splitlines() == ["进程", "地址空间"]


def test_missing_office_converter_is_reported_as_unavailable(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    source = tmp_path / "course.doc"
    source.write_bytes(OLE_HEADER)
    monkeypatch.setattr(documents, "get_settings", lambda: Settings(office_converter_path=""))
    monkeypatch.setattr(documents.shutil, "which", lambda _candidate: None)

    with pytest.raises(LegacyConverterUnavailableError) as error:
        extract_document(source)

    assert error.value.status_code == 422
    assert error.value.code == "LEGACY_CONVERTER_UNAVAILABLE"


def test_failed_and_timed_out_office_conversions_are_reported(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    source = tmp_path / "course.ppt"
    source.write_bytes(OLE_HEADER)
    monkeypatch.setattr(documents, "resolve_office_converter", lambda: "soffice")
    monkeypatch.setattr(documents, "get_settings", lambda: Settings())
    monkeypatch.setattr(
        documents.subprocess,
        "run",
        lambda command, **_kwargs: subprocess.CompletedProcess(command, 1, b"", b"error"),
    )

    with pytest.raises(LegacyConversionFailedError) as failed:
        extract_document(source)
    assert failed.value.code == "LEGACY_CONVERSION_FAILED"

    def time_out(command: list[str], **_kwargs) -> subprocess.CompletedProcess:
        raise subprocess.TimeoutExpired(command, 1)

    monkeypatch.setattr(documents.subprocess, "run", time_out)

    with pytest.raises(LegacyConversionFailedError, match="超时"):
        extract_document(source)


def test_windows_launcher_is_replaced_with_the_blocking_variant(tmp_path: Path) -> None:
    launcher = tmp_path / "soffice.exe"
    launcher.write_bytes(b"")
    console = tmp_path / "soffice.com"
    console.write_bytes(b"")

    assert documents._blocking_converter(str(launcher)) == str(console)
    assert documents._blocking_converter(str(console)) == str(console)


def test_empty_and_corrupt_documents_are_rejected(tmp_path: Path) -> None:
    empty_pdf = tmp_path / "empty.pdf"
    document = pymupdf.open()
    document.new_page()
    document.save(empty_pdf)
    document.close()
    corrupt_pdf = tmp_path / "corrupt.pdf"
    corrupt_pdf.write_text("not a PDF", encoding="utf-8")

    with pytest.raises(DocumentContentError, match="没有可提取"):
        extract_document(empty_pdf)
    with pytest.raises(DocumentContentError, match="损坏"):
        extract_document(corrupt_pdf)


def test_chunker_applies_size_overlap_and_keeps_source_location() -> None:
    settings = Settings(chunk_size_chars=200, chunk_overlap_chars=40, chunk_min_chars=20)
    text = "操作系统课程内容。" * 150
    segments = [ExtractedSegment(text, SourceLocation("PDF_PAGE", page_number=3), 1)]

    chunks = StructuredChunker(settings).chunk(segments)

    assert len(chunks) > 1
    assert all(len(chunk.content) <= 200 for chunk in chunks)
    assert chunks[1].content[:40] == chunks[0].content[-40:]
    assert all(chunk.location.page_number == 3 for chunk in chunks)
    assert [chunk.chunk_index for chunk in chunks] == list(range(len(chunks)))


def test_chunker_combines_docx_paragraphs_but_never_crosses_pdf_pages() -> None:
    settings = Settings(chunk_size_chars=300, chunk_overlap_chars=40, chunk_min_chars=20)
    docx_segments = [
        ExtractedSegment(
            f"段落 {index} 的操作系统内容，包含足够的有效文字。",
            SourceLocation(
                "DOCX_PARAGRAPH",
                heading="进程",
                heading_level=1,
                paragraph_start=index,
                paragraph_end=index,
            ),
            index,
        )
        for index in range(1, 4)
    ]
    pdf_segments = [
        ExtractedSegment(
            f"第 {page} 页包含足够长度的课程内容，不能与其他页合并。",
            SourceLocation("PDF_PAGE", page_number=page),
            page,
        )
        for page in (1, 2)
    ]

    docx_chunks = StructuredChunker(settings).chunk(docx_segments)
    pdf_chunks = StructuredChunker(settings).chunk(pdf_segments)

    assert len(docx_chunks) == 1
    assert docx_chunks[0].location.paragraph_start == 1
    assert docx_chunks[0].location.paragraph_end == 3
    assert len(pdf_chunks) == 2
    assert [chunk.location.page_number for chunk in pdf_chunks] == [1, 2]


def test_blank_segments_and_control_characters_do_not_enter_index() -> None:
    settings = Settings(chunk_min_chars=20)
    chunker = StructuredChunker(settings)

    assert clean_text("  进程\x00  调度\n\n\n  线程  ") == "进程 调度\n\n线程"
    with pytest.raises(DocumentContentError, match="足够长度"):
        chunker.chunk([
            ExtractedSegment(" \n ", SourceLocation("PDF_PAGE", page_number=1), 1),
            ExtractedSegment("太短", SourceLocation("PDF_PAGE", page_number=2), 2),
        ])


def test_invisible_characters_are_removed_but_joining_characters_are_kept() -> None:
    assert clean_text("进\u200b程调\ufeff度") == "进程调度"
    assert clean_text("线程\u00ad调度") == "线程调度"
    assert clean_text("👩\u200d💻") == "👩\u200d💻"
    assert clean_text("می\u200cشود") == "می\u200cشود"


def test_unreadable_source_file_uses_a_dedicated_error_code(tmp_path: Path) -> None:
    missing = tmp_path / "missing.pdf"

    with pytest.raises(StorageFileUnreadableError) as error:
        extract_document(missing)

    assert error.value.code == "STORAGE_FILE_UNREADABLE"
    assert error.value.status_code == 422
    assert error.value.retryable is False


def test_chunks_expose_serializable_source_metadata() -> None:
    chunk = DocumentChunk(
        content="进程是资源分配的基本单位，内容长度满足分段要求。",
        original_text="进程是资源分配的基本单位，内容长度满足分段要求。",
        location=SourceLocation(
            "DOCX_PARAGRAPH",
            heading="进程",
            heading_level=1,
            paragraph_start=2,
            paragraph_end=2,
        ),
        chunk_index=0,
    )

    assert chunk.location.as_dict() == {
        "sourceType": "DOCX_PARAGRAPH",
        "heading": "进程",
        "headingLevel": 1,
        "paragraphStart": 2,
        "paragraphEnd": 2,
    }
