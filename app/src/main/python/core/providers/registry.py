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
"""Provider 注册表：按来源 id 取实现、列全部源与能力。

约定：

- 默认注册禁漫（``jm``）与 Pixiv（``pixiv``）；
- 未知来源抛 ``ProviderError(KIND_UNSUPPORTED, ...)``，由 bridge ``_fail`` 转成界面可读错误；
- 条目顺序固定（禁漫在前），界面切换源的顺序稳定。
"""

from core.net import KIND_UNSUPPORTED, ProviderError

# 有序注册表：source -> Provider 实例。默认含禁漫与 Pixiv。
_PROVIDERS = {}


def _build_default():
    from core.providers.jm import JmProvider
    from core.providers.pixiv.provider import PixivProvider
    _PROVIDERS["jm"] = JmProvider()
    _PROVIDERS["pixiv"] = PixivProvider()


_build_default()


def register(provider):
    """注册（或替换）一个 Provider 实例；返回实例本身。"""
    if not provider or not provider.source:
        raise ValueError("Provider 缺少 source")
    _PROVIDERS[str(provider.source)] = provider
    return provider


def normalize_source(source):
    """规范化来源 id：空值回退为 ``jm``（兼容旧调用方的无 source 调用）。"""
    key = str(source or "").strip().lower()
    return key or "jm"


def get(source="jm"):
    """按来源 id 取 Provider；未知来源抛 ``ProviderError(KIND_UNSUPPORTED)``。"""
    key = normalize_source(source)
    provider = _PROVIDERS.get(key)
    if provider is None:
        raise ProviderError(KIND_UNSUPPORTED, "暂不支持的内容源：%s" % key)
    return provider


def has(source):
    return normalize_source(source) in _PROVIDERS


def list_providers():
    """全部已注册 Provider（按注册顺序）。"""
    return list(_PROVIDERS.values())


def sources():
    """已注册的来源 id 列表（按注册顺序）。"""
    return list(_PROVIDERS.keys())


def capabilities(source="jm"):
    """某来源的能力字典（扁平字段）。"""
    return get(source).capabilities().to_dict()


def providers_state():
    """供 ``bridge.providers_state()`` 输出：每个源的扁平能力字段 + 嵌套 capabilities。"""
    return [provider.capabilities().to_entry() for provider in list_providers()]
