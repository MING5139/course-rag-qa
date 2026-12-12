"""Generate the two-course evaluation corpus used by the M6 manual evaluation set.

Run with the RAG service virtual environment:

    rag-service/.venv/Scripts/python.exe evaluation/generate_documents.py
"""

from pathlib import Path

import pymupdf
from docx import Document
from pptx import Presentation

DOCUMENTS = Path(__file__).resolve().parent / "documents"

OPERATING_SYSTEM_PDF = [
    """第一章 进程与线程

进程是程序的一次执行过程，是操作系统进行资源分配和调度的基本单位。每个进程都拥有独立的虚拟地址空间，
进程之间不能直接访问对方的内存。

线程是进程内的一条执行流，是 CPU 调度的基本单位。同一进程中的线程共享地址空间、文件描述符和信号处理
函数，但每个线程都拥有独立的程序计数器、寄存器和栈。""",
    """第二章 进程状态与通信

进程在就绪、运行和阻塞三种基本状态之间转换。就绪进程等待调度程序分配处理器，运行进程占用处理器，
阻塞进程等待某个事件完成。

进程间通信的常见方式包括管道、消息队列、共享内存和套接字。共享内存的传输速度最快，但需要信号量等
同步机制保证互斥访问。""",
    """第三章 死锁

死锁是指多个进程相互等待对方释放资源而无法继续执行的状态。死锁的产生需要同时满足四个必要条件：
互斥条件、占有并等待条件、不可抢占条件和循环等待条件。破坏其中任意一个条件就可以避免死锁。

银行家算法在分配资源之前判断系统是否仍处于安全状态，只有在安全状态下才真正分配资源，从而避免死锁。""",
]

OPERATING_SYSTEM_DOCX = [
    ("分页与地址转换", "分页把进程的虚拟地址空间划分为固定大小的页，把物理内存划分为同样大小的页框，页表记录页与页框的映射关系。"),
    ("虚拟内存与缺页中断", "虚拟内存允许进程只把一部分地址空间驻留在物理内存中，其余部分保存在磁盘。按需调页在访问未驻留页面时触发缺页中断，由操作系统把页面调入内存后重新执行该指令。"),
    ("页面置换算法", "常见的页面置换算法包括先进先出（FIFO）、最近最久未使用（LRU）和 Clock 算法。LRU 淘汰最近最久没有被访问的页面，命中率通常优于 FIFO，但需要记录访问顺序，实现成本较高。"),
    ("分段管理", "分段按照程序的逻辑单元划分地址空间，每个段有独立的段基址和段长。分段便于实现共享和保护，但容易产生外部碎片。"),
    ("写时复制", "写时复制在 fork 之后让父子进程共享同一批物理页面，并把这些页面标记为只读。当任意一方尝试写入时，操作系统才复制该页面并恢复写权限，从而减少复制开销。"),
]

OPERATING_SYSTEM_PPTX = [
    ("文件与 inode", [
        "文件系统使用 inode 记录文件的元数据，包括权限、所有者、大小和时间戳。",
        "文件内容保存在数据块中，inode 记录数据块的位置。",
        "目录项保存文件名与 inode 编号的对应关系。",
    ]),
    ("硬链接与符号链接", [
        "硬链接直接指向同一个 inode，删除其中一个链接不会删除文件数据。",
        "符号链接保存目标路径，目标文件被删除后符号链接随之失效。",
        "硬链接不能跨越文件系统，符号链接可以指向任意路径。",
    ]),
    ("日志文件系统", [
        "日志文件系统先把即将进行的修改写入日志，再修改实际数据。",
        "系统崩溃后可以根据日志重放或撤销操作，恢复文件系统的一致性。",
    ]),
    ("磁盘调度", [
        "先来先服务（FCFS）按请求到达顺序服务磁头，公平但平均寻道距离较长。",
        "电梯算法（SCAN）沿一个方向移动磁头并服务沿途请求，到达磁盘一端后反向移动，可以避免饥饿。",
    ]),
]

DATA_STRUCTURE_PDF = [
    """第一章 二叉搜索树

二叉搜索树满足左子树所有结点值小于根结点、右子树所有结点值大于根结点。对二叉搜索树进行中序遍历，
可以得到一个递增有序序列。

在随机插入的情况下，二叉搜索树的平均查找时间复杂度为 O(log n)。如果按递增顺序插入结点，树会退化为
链表，查找时间复杂度退化为 O(n)。""",
    """第二章 平衡二叉树与堆

平衡二叉树（AVL 树）通过旋转操作保持任意结点左右子树的高度差不超过 1，从而保证查找、插入和删除的
时间复杂度都是 O(log n)。

堆是一种完全二叉树。最大堆中每个结点都不小于它的子结点，堆顶就是最大元素；最小堆则相反。堆排序利用
堆顶元素实现选择排序。""",
    """第三章 哈夫曼树与 B+ 树

哈夫曼树是带权路径长度最小的二叉树，叶子结点的权值越大路径越短，常用于构造无歧义的前缀编码。

B+ 树把全部数据存放在叶子结点中，并用链表把叶子结点按顺序连接起来，非叶子结点只保存索引键，因此
非常适合磁盘索引和范围查询。""",
]

DATA_STRUCTURE_DOCX = [
    ("快速排序", "快速排序选择一个基准元素，把序列划分为小于基准和大于基准的两部分，再递归排序。平均时间复杂度为 O(n log n)，最坏情况下退化为 O(n^2)，属于不稳定排序。"),
    ("归并排序", "归并排序把序列不断二分后合并有序子序列。它是稳定排序，时间复杂度恒为 O(n log n)，但需要 O(n) 的辅助空间。"),
    ("堆排序", "堆排序先建立堆，然后反复取出堆顶元素并调整剩余元素。时间复杂度为 O(n log n)，空间复杂度为 O(1)，属于不稳定排序。"),
    ("二分查找", "二分查找要求数组已经有序。每次比较后查找区间缩小一半，时间复杂度为 O(log n)；在无序数组上不能直接使用。"),
    ("哈希表", "哈希表通过散列函数把关键字映射到存储位置，平均查找时间为 O(1)。冲突处理方式包括链地址法和开放寻址法，装填因子过高会显著降低性能。"),
]

DATA_STRUCTURE_PPTX = [
    ("图的存储", [
        "邻接矩阵用二维数组表示边，空间复杂度为 O(n^2)，适合稠密图。",
        "邻接表为每个顶点保存相邻顶点列表，空间复杂度为 O(n + e)，适合稀疏图。",
    ]),
    ("广度优先搜索", [
        "广度优先搜索（BFS）使用队列保存待访问结点，按层访问。",
        "在无权图中，BFS 第一次到达某个结点时的层数就是最短路径长度。",
    ]),
    ("深度优先搜索", [
        "深度优先搜索（DFS）使用栈或递归实现，沿着一条路径深入到尽头后回溯。",
        "DFS 常用于拓扑排序、连通性判断和寻找环。",
    ]),
    ("最短路径与拓扑排序", [
        "Dijkstra 算法用于边权非负的单源最短路径，配合优先队列可以获得较高的效率。",
        "拓扑排序要求有向无环图，如果图中存在环则不存在拓扑序列。",
    ]),
]


def write_pdf(path: Path, pages: list[str]) -> None:
    document = pymupdf.open()
    for content in pages:
        page = document.new_page()
        page.insert_textbox((72, 72, 520, 720), content, fontname="china-s", fontsize=11)
    document.save(path)
    document.close()


def write_docx(path: Path, sections: list[tuple[str, str]]) -> None:
    document = Document()
    for heading, body in sections:
        document.add_heading(heading, level=1)
        document.add_paragraph(body)
    document.save(path)


def write_pptx(path: Path, slides: list[tuple[str, list[str]]]) -> None:
    presentation = Presentation()
    for title, bullets in slides:
        slide = presentation.slides.add_slide(presentation.slide_layouts[1])
        slide.shapes.title.text = title
        body = slide.placeholders[1].text_frame
        body.text = bullets[0]
        for bullet in bullets[1:]:
            body.add_paragraph().text = bullet
    presentation.save(path)


def main() -> None:
    DOCUMENTS.mkdir(parents=True, exist_ok=True)
    write_pdf(DOCUMENTS / "操作系统-进程与线程.pdf", OPERATING_SYSTEM_PDF)
    write_docx(DOCUMENTS / "操作系统-内存管理.docx", OPERATING_SYSTEM_DOCX)
    write_pptx(DOCUMENTS / "操作系统-文件系统.pptx", OPERATING_SYSTEM_PPTX)
    write_pdf(DOCUMENTS / "数据结构-树与二叉树.pdf", DATA_STRUCTURE_PDF)
    write_docx(DOCUMENTS / "数据结构-排序与查找.docx", DATA_STRUCTURE_DOCX)
    write_pptx(DOCUMENTS / "数据结构-图与最短路径.pptx", DATA_STRUCTURE_PPTX)
    print(f"evaluation documents written to {DOCUMENTS}")


if __name__ == "__main__":
    main()
