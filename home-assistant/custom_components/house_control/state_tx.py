"""Lock-safe state transactions and coalesced store persistence for House Control."""

from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager
from typing import Any, AsyncIterator, Callable


class CoalescedStoreSaver:
    """Coalesces rapid store writes via async_delay_save (or debounce task) with explicit flush."""

    def __init__(self, store: Any, state: Any, delay_sec: float = 1.5) -> None:
        self._store = store
        self._state = state
        self._delay_sec = max(0.05, float(delay_sec))
        self._dirty = False
        self._pending_task: asyncio.Task[None] | None = None

    def _cancel_pending(self) -> None:
        if self._pending_task is not None and not self._pending_task.done():
            self._pending_task.cancel()
        self._pending_task = None

    def schedule_save(self) -> None:
        """Schedule a coalesced disk write for the current state snapshot."""
        self._dirty = True
        if hasattr(self._store, "async_delay_save"):
            self._store.async_delay_save(lambda: self._state.data, self._delay_sec)
            return
        if self._pending_task is not None and not self._pending_task.done():
            return

        async def _debounced() -> None:
            try:
                await asyncio.sleep(self._delay_sec)
                if self._dirty:
                    self._dirty = False
                    await self._store.async_save(self._state.data)
            except asyncio.CancelledError:
                return

        try:
            loop = asyncio.get_running_loop()
            self._pending_task = loop.create_task(_debounced())
        except RuntimeError:
            self._pending_task = None

    async def async_save(self) -> None:
        """Coalesced save callable suitable for runtime['save']."""
        self.schedule_save()

    async def async_flush(self, *, force: bool = False) -> None:
        """Flush any dirty state immediately to storage."""
        self._cancel_pending()
        if not force and not self._dirty:
            return
        self._dirty = False
        await self._store.async_save(self._state.data)

    async def async_save_immediate(self) -> None:
        """Durable immediate save for security-critical state commits."""
        await self.async_flush(force=True)


class _TxContext:
    def __init__(self, initial: list[str] | None = None) -> None:
        self.changed: list[str] = list(dict.fromkeys(initial or []))

    def mark(self, section: str) -> None:
        if section and section not in self.changed:
            self.changed.append(section)


@asynccontextmanager
async def state_transaction(
    runtime: dict[str, Any],
    *,
    changed: list[str] | None = None,
    immediate: bool = False,
) -> AsyncIterator[_TxContext]:
    """Acquire runtime lock, commit coalesced or immediate save under lock, then notify outside."""
    tx = _TxContext(changed)
    lock: asyncio.Lock = runtime["lock"]
    save_fn: Callable[[], Any] = (
        runtime.get("save_immediate") or runtime["save"]
        if immediate
        else runtime["save"]
    )
    async with lock:
        yield tx
        if tx.changed:
            await save_fn()
    if tx.changed:
        notify = runtime.get("notify")
        if callable(notify):
            notify(list(tx.changed))
