import re
import shutil
import subprocess
import tempfile
import unicodedata
from collections.abc import Iterator
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Protocol

import pymupdf
from docx import Document
from pptx import Presentation

from app.errors import (
    DocumentContentError,
    LegacyConversionFailedError,
    LegacyConverterUnavailableError,
    ServiceError,
    StorageFileUnreadableError,
)
from app.settings import Settings, get_settings

# ZWJ/ZWNJ are format characters too, but they join emoji and shape Persian and Indic text.
INVISIBLE_CHARACTERS = frozenset({"\u200b", "\u00ad", "\ufeff"})


@dataclass(frozen=True)
class SourceLocation:
    source_type: str
    page_number: int | None = None
    slide_number: int | None = None
    heading: str | None = None
    heading_level: int | None = None
    paragraph_start: int | None = None
    paragraph_end: int | None = None

    def as_dict(self) -> dict[str, Any]:
        values = {
            "sourceType": self.source_type,
            "pageNumber": self.page_number,
            "slideNumber": self.slide_number,
            "heading": self.heading,
            "headingLevel": self.heading_level,
            "paragraphStart": self.paragraph_start,
            "paragraphEnd": self.paragraph_end,
        }
        return {key: value for key, value in values.items() if value is not None}


@dataclass(frozen=True)
class ExtractedSegment:
    text: str
    location: SourceLocation
    order: int


@dataclass(frozen=True)
class DocumentChunk:
    content: str
    original_text: str
    location: SourceLocation
    chunk_index: int


class DocumentParser(Protocol):
    def parse(self, path: Path) -> list[ExtractedSegment]: ...


def clean_text(text: str) -> str:
    without_controls = "".join(
        character
        for character in text.replace("\r\n", "\n").replace("\r", "\n")
        if character in "\n\t"
        or (
            unicodedata.category(character) != "Cc"
            and character not in INVISIBLE_CHARACTERS
        )
    )
    lines = [re.sub(r"[ \t\u00a0]+", " ", line).strip() for line in without_controls.split("\n")]
    return re.sub(r"\n{3,}", "\n\n", "\n".join(lines)).strip()


class PdfParser:
    def parse(self, path: Path) -> list[ExtractedSegment]:
        try:
            with pymupdf.open(path) as document:
                page_texts = [page.get_text("text", sort=True) for page in document]
        except Exception as exception:
            raise DocumentContentError("PDF 文件已损坏或无法解析", exception) from exception
        repeated_lines = self._repeated_edge_lines(page_texts)
        segments = []
        for index, text in enumerate(page_texts, start=1):
            lines = [
                line for line in text.splitlines()
                if line.strip() not in repeated_lines
            ]
            cleaned = clean_text("\n".join(lines))
            if cleaned:
                segments.append(ExtractedSegment(
                    cleaned,
                    SourceLocation(source_type="PDF_PAGE", page_number=index),
                    index,
                ))
        return segments

    @staticmethod
    def _repeated_edge_lines(page_texts: list[str]) -> set[str]:
        if len(page_texts) < 2:
            return set()
        edge_sets = []
        for text in page_texts:
            lines = [line.strip() for line in text.splitlines() if line.strip()]
            edge_sets.append(set(lines[:2] + lines[-2:]))
        common = set.intersection(*edge_sets) if edge_sets else set()
        return {line for line in common if len(line) <= 120}


class DocxParser:
    def parse(self, path: Path) -> list[ExtractedSegment]:
        try:
            document = Document(path)
        except Exception as exception:
            raise DocumentContentError("DOCX 文件已损坏或无法解析", exception) from exception
        segments = []
        heading = None
        heading_level = None
        for paragraph_number, paragraph in enumerate(document.paragraphs, start=1):
            cleaned = clean_text(paragraph.text)
            if not cleaned:
                continue
            style_name = paragraph.style.name if paragraph.style else ""
            match = re.search(r"(?:Heading|标题)\s*(\d+)", style_name, re.IGNORECASE)
            if match:
                heading = cleaned
                heading_level = int(match.group(1))
            segments.append(ExtractedSegment(
                cleaned,
                SourceLocation(
                    source_type="DOCX_PARAGRAPH",
                    heading=heading,
                    heading_level=heading_level,
                    paragraph_start=paragraph_number,
                    paragraph_end=paragraph_number,
                ),
                paragraph_number,
            ))
        return segments


class PptxParser:
    def parse(self, path: Path) -> list[ExtractedSegment]:
        try:
            presentation = Presentation(path)
        except Exception as exception:
            raise DocumentContentError("PPTX 文件已损坏或无法解析", exception) from exception
        segments = []
        for slide_number, slide in enumerate(presentation.slides, start=1):
            texts = []
            for shape in sorted(slide.shapes, key=_shape_position):
                if shape.has_text_frame:
                    text = clean_text("\n".join(
                        paragraph.text for paragraph in shape.text_frame.paragraphs
                    ))
                    if text:
                        texts.append(text)
            if texts:
                segments.append(ExtractedSegment(
                    "\n".join(texts),
                    SourceLocation(source_type="PPTX_SLIDE", slide_number=slide_number),
                    slide_number,
                ))
        return segments


def _shape_position(shape: Any) -> tuple[bool, int, int]:
    # Placeholders that inherit their position from the layout report None; keep them last.
    return shape.top is None, shape.top or 0, shape.left or 0


def resolve_office_converter() -> str:
    configured = get_settings().office_converter_path.strip()
    if configured:
        return _blocking_converter(configured)
    for candidate in ("soffice.com", "soffice", "libreoffice"):
        found = shutil.which(candidate)
        if found:
            return _blocking_converter(found)
    raise LegacyConverterUnavailableError(
        "服务端未安装 LibreOffice，无法解析 .doc/.ppt，请另存为 .docx/.pptx 后上传"
    )


def _blocking_converter(converter: str) -> str:
    # On Windows soffice.exe detaches and returns before the conversion finishes; soffice.com waits.
    if converter.lower().endswith(".exe"):
        console_variant = converter[:-4] + ".com"
        if Path(console_variant).is_file():
            return console_variant
    return converter


@contextmanager
def convert_legacy_office(path: Path, target_suffix: str) -> Iterator[Path]:
    converter = resolve_office_converter()
    timeout = get_settings().office_conversion_timeout_seconds
    with tempfile.TemporaryDirectory(prefix="course-rag-office-") as workspace:
        output_dir = Path(workspace) / "out"
        output_dir.mkdir()
        profile_dir = Path(workspace) / "profile"
        command = [
            converter,
            "--headless",
            "--norestore",
            "--invisible",
            f"-env:UserInstallation={profile_dir.as_uri()}",
            "--convert-to",
            target_suffix.lstrip("."),
            "--outdir",
            str(output_dir),
            str(path),
        ]
        try:
            completed = subprocess.run(
                command, capture_output=True, timeout=timeout, check=False
            )
        except subprocess.TimeoutExpired as exception:
            raise LegacyConversionFailedError(
                "旧版 Office 文档转换超时，请另存为 .docx/.pptx 后重试", exception
            ) from exception
        except OSError as exception:
            raise LegacyConverterUnavailableError(
                "服务端无法启动 LibreOffice，无法解析 .doc/.ppt，请另存为 .docx/.pptx 后上传",
                exception,
            ) from exception
        converted = output_dir / f"{path.stem}{target_suffix}"
        if completed.returncode != 0 or not converted.is_file():
            raise LegacyConversionFailedError(
                "旧版 Office 文档转换失败，请另存为 .docx/.pptx 后重试",
                RuntimeError(f"converter exited with {completed.returncode}"),
            )
        yield converted


class LegacyOfficeParser:
    def __init__(self, target_suffix: str, parser: DocumentParser) -> None:
        self.target_suffix = target_suffix
        self.parser = parser

    def parse(self, path: Path) -> list[ExtractedSegment]:
        with convert_legacy_office(path, self.target_suffix) as converted:
            return self.parser.parse(converted)


def parser_for(path: Path) -> DocumentParser:
    suffix = path.suffix.lower()
    if suffix == ".pdf":
        return PdfParser()
    if suffix == ".docx":
        return DocxParser()
    if suffix == ".pptx":
        return PptxParser()
    if suffix == ".doc":
        return LegacyOfficeParser(".docx", DocxParser())
    if suffix == ".ppt":
        return LegacyOfficeParser(".pptx", PptxParser())
    raise DocumentContentError("仅支持 PDF、DOC、DOCX、PPT 和 PPTX 文档")


def extract_document(path: Path) -> list[ExtractedSegment]:
    if not path.is_file():
        raise StorageFileUnreadableError("服务端无法读取原始文件", stage="PARSING")
    try:
        segments = parser_for(path).parse(path)
    except ServiceError:
        raise
    except Exception as exception:
        raise DocumentContentError(
            "文档解析失败，文件可能已损坏或包含不支持的结构", exception
        ) from exception
    if not any(clean_text(segment.text) for segment in segments):
        raise DocumentContentError("文档没有可提取的有效文字")
    return segments


class StructuredChunker:
    def __init__(self, settings: Settings) -> None:
        if settings.chunk_overlap_chars >= settings.chunk_size_chars:
            raise ValueError("chunk_overlap_chars must be smaller than chunk_size_chars")
        self.size = settings.chunk_size_chars
        self.overlap = settings.chunk_overlap_chars
        self.minimum = settings.chunk_min_chars

    def chunk(self, segments: list[ExtractedSegment]) -> list[DocumentChunk]:
        chunks = []
        for group in self._groups(segments):
            text = clean_text("\n".join(segment.text for segment in group))
            if len(text) < self.minimum:
                continue
            for part in self._split(text):
                cleaned = clean_text(part)
                if len(cleaned) >= self.minimum:
                    chunks.append(DocumentChunk(
                        content=cleaned,
                        original_text=cleaned,
                        location=self._combined_location(group),
                        chunk_index=len(chunks),
                    ))
        if not chunks:
            raise DocumentContentError("文档没有足够长度的有效文字，无法建立知识分段")
        return chunks

    def _groups(self, segments: list[ExtractedSegment]) -> list[list[ExtractedSegment]]:
        groups: list[list[ExtractedSegment]] = []
        for segment in sorted(segments, key=lambda item: item.order):
            if not clean_text(segment.text):
                continue
            same_group = (
                groups
                and self._group_key(groups[-1][-1].location) == self._group_key(segment.location)
            )
            if same_group:
                groups[-1].append(segment)
            else:
                groups.append([segment])
        return groups

    @staticmethod
    def _group_key(location: SourceLocation) -> tuple[Any, ...]:
        if location.source_type == "DOCX_PARAGRAPH":
            return location.source_type, location.heading, location.heading_level
        if location.source_type == "PDF_PAGE":
            return location.source_type, location.page_number
        return location.source_type, location.slide_number

    @staticmethod
    def _combined_location(group: list[ExtractedSegment]) -> SourceLocation:
        first = group[0].location
        last = group[-1].location
        if first.source_type == "DOCX_PARAGRAPH":
            return SourceLocation(
                source_type=first.source_type,
                heading=first.heading,
                heading_level=first.heading_level,
                paragraph_start=first.paragraph_start,
                paragraph_end=last.paragraph_end,
            )
        return first

    def _split(self, text: str) -> list[str]:
        if len(text) <= self.size:
            return [text]
        parts = []
        start = 0
        while start < len(text):
            hard_end = min(start + self.size, len(text))
            end = hard_end
            if hard_end < len(text):
                minimum_boundary = start + int(self.size * 0.6)
                boundaries = [
                    text.rfind(marker, minimum_boundary, hard_end)
                    for marker in ("。", "！", "？", "；", "\n")
                ]
                boundary = max(boundaries)
                if boundary >= minimum_boundary:
                    end = boundary + 1
            parts.append(text[start:end])
            if end >= len(text):
                break
            start = max(end - self.overlap, start + 1)
        return parts
