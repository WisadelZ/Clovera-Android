# -*- coding: utf-8 -*-
# Copyright (C) 2026 WisadelZ
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <https://www.gnu.org/licenses/>.
"""常驻有界线程池：桥接层并行取数不反复新建/销毁线程池（避免 TLS 反复握手）。

池按用途命名、全局复用：
- ``pixiv-api``：API 并发（8）；
- ``pixiv-image``：图片并发（12，另受 ``net.image_gate()`` 全局 ≤16 约束）；
- ``pixiv-bg``：SWR 后台刷新（4）。
"""

import atexit
import threading
from concurrent.futures import ThreadPoolExecutor

_POOL_SIZES = {
    "pixiv-api": 8,
    "pixiv-image": 12,
    "pixiv-bg": 4,
}

_pools = {}
_pools_lock = threading.Lock()


def pool(name):
    """取命名常驻线程池（不存在则创建；大小取 ``_POOL_SIZES``，缺省 4）。"""
    key = str(name or "default")
    size = int(_POOL_SIZES.get(key, 4))
    with _pools_lock:
        executor = _pools.get(key)
        if executor is None or int(getattr(executor, "_max_workers", 0) or 0) != size:
            executor = ThreadPoolExecutor(max_workers=size, thread_name_prefix=key)
            _pools[key] = executor
        return executor


def submit(name, fn, *args, **kwargs):
    """把任务提交到命名常驻线程池，返回 Future。"""
    return pool(name).submit(fn, *args, **kwargs)


def shutdown_all(wait=False):
    """关闭全部常驻线程池（测试或进程退出时用）。"""
    with _pools_lock:
        pools = list(_pools.values())
        _pools.clear()
    for executor in pools:
        try:
            executor.shutdown(wait=wait)
        except Exception:
            pass


atexit.register(shutdown_all)
