package com.example.template

data class PythonTemplateFile(
    val fileName: String,
    val badge: String,
    val description: String,
    val code: String
)

object PythonTemplateRepository {

    val files: List<PythonTemplateFile> = listOf(
        PythonTemplateFile(
            fileName = "pyproject.toml",
            badge = "CONFIG",
            description = "Single-project Python 3.11+ package manifest with MCP, Ollama, and Rich CLI.",
            code = """
[project]
name = "daypilot-agent"
version = "0.2.0"
description = "Personal AI daily manager with SQLite recurring tasks, MCP tools, and an Ollama human-in-the-loop agent."
requires-python = ">=3.11"
dependencies = [
    "mcp>=1.6.0",
    "ollama>=0.4.7",
    "pydantic>=2.10.0",
    "rich>=13.9.4",
]

[project.scripts]
daypilot = "agent:main"

[build-system]
requires = ["hatchling"]
build-backend = "hatchling.build"
            """.trimIndent()
        ),
        PythonTemplateFile(
            fileName = "db.py",
            badge = "SQLITE",
            description = "SQLite storage layer with the `frequency` field ('none', 'daily', 'weekly'), auto-migration, and recurring roll-forward on completion.",
            code = """
from __future__ import annotations

import sqlite3
from contextlib import contextmanager
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any, Iterator, Literal

Frequency = Literal["none", "daily", "weekly"]
VALID_FREQUENCIES: tuple[str, ...] = ("none", "daily", "weekly")
DB_PATH = Path(__file__).parent / "daypilot.db"


@contextmanager
def get_connection(db_path: Path = DB_PATH) -> Iterator[sqlite3.Connection]:
    conn = sqlite3.connect(db_path)
    conn.row_factory = sqlite3.Row
    try:
        yield conn
        conn.commit()
    finally:
        conn.close()


def init_db(db_path: Path = DB_PATH) -> None:
    with get_connection(db_path) as conn:
        conn.execute(
            '''
            CREATE TABLE IF NOT EXISTS tasks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                notes TEXT NOT NULL DEFAULT '',
                category TEXT NOT NULL DEFAULT 'Focus',
                priority TEXT NOT NULL DEFAULT 'MEDIUM'
                    CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW')),
                due_date TEXT NOT NULL,
                due_time TEXT NOT NULL DEFAULT '09:00',
                frequency TEXT NOT NULL DEFAULT 'none'
                    CHECK (frequency IN ('none', 'daily', 'weekly')),
                status TEXT NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'COMPLETED')),
                completed_count INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL
            )
            '''
        )
        # Lightweight migration for databases created before recurring tasks were added.
        cols = {
            row["name"]
            for row in conn.execute("PRAGMA table_info(tasks)").fetchall()
        }
        if "frequency" not in cols:
            conn.execute(
                "ALTER TABLE tasks ADD COLUMN frequency TEXT NOT NULL DEFAULT 'none'"
            )
        if "completed_count" not in cols:
            conn.execute(
                "ALTER TABLE tasks ADD COLUMN completed_count INTEGER NOT NULL DEFAULT 0"
            )


def _normalize_frequency(frequency: str | None) -> str:
    value = (frequency or "none").strip().lower()
    if value not in VALID_FREQUENCIES:
        raise ValueError(
            f"Invalid frequency '{frequency}'. Expected one of {VALID_FREQUENCIES}."
        )
    return value


def list_tasks(
    status: str | None = None,
    frequency: str | None = None,
    db_path: Path = DB_PATH,
) -> list[dict[str, Any]]:
    query = "SELECT * FROM tasks WHERE 1=1"
    params: list[Any] = []
    if status:
        query += " AND status = ?"
        params.append(status.strip().upper())
    if frequency:
        query += " AND frequency = ?"
        params.append(_normalize_frequency(frequency))
    query += " ORDER BY CASE status WHEN 'PENDING' THEN 0 ELSE 1 END, due_date ASC, due_time ASC"
    with get_connection(db_path) as conn:
        rows = conn.execute(query, params).fetchall()
    return [dict(row) for row in rows]


def create_task(
    title: str,
    due_date: str | None = None,
    due_time: str = "09:00",
    priority: str = "MEDIUM",
    category: str = "Focus",
    frequency: str = "none",
    notes: str = "",
    db_path: Path = DB_PATH,
) -> dict[str, Any]:
    freq = _normalize_frequency(frequency)
    prio = priority.strip().upper()
    if prio not in ("HIGH", "MEDIUM", "LOW"):
        prio = "MEDIUM"
    due = due_date or date.today().isoformat()
    created_at = datetime.utcnow().isoformat(timespec="seconds") + "Z"

    with get_connection(db_path) as conn:
        cur = conn.execute(
            '''
            INSERT INTO tasks (title, notes, category, priority, due_date, due_time, frequency, status, completed_count, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?)
            ''',
            (title.strip(), notes.strip(), category.strip(), prio, due, due_time.strip(), freq, created_at),
        )
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (cur.lastrowid,)).fetchone()
    return dict(row)


def update_task(
    task_id: int,
    title: str | None = None,
    due_date: str | None = None,
    due_time: str | None = None,
    priority: str | None = None,
    category: str | None = None,
    frequency: str | None = None,
    notes: str | None = None,
    db_path: Path = DB_PATH,
) -> dict[str, Any]:
    with get_connection(db_path) as conn:
        existing = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        if existing is None:
            raise ValueError(f"Task #{task_id} not found.")
        updated_fields = {
            "title": title.strip() if title else existing["title"],
            "due_date": due_date.strip() if due_date else existing["due_date"],
            "due_time": due_time.strip() if due_time else existing["due_time"],
            "priority": priority.strip().upper() if priority else existing["priority"],
            "category": category.strip() if category else existing["category"],
            "frequency": _normalize_frequency(frequency) if frequency else existing["frequency"],
            "notes": notes.strip() if notes is not None else existing["notes"],
        }
        conn.execute(
            '''
            UPDATE tasks
            SET title = :title,
                due_date = :due_date,
                due_time = :due_time,
                priority = :priority,
                category = :category,
                frequency = :frequency,
                notes = :notes
            WHERE id = :id
            ''',
            {**updated_fields, "id": task_id},
        )
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
    return dict(row)


def complete_task(task_id: int, db_path: Path = DB_PATH) -> dict[str, Any]:
    '''Complete a task; roll forward daily (+1d) and weekly (+7d) recurring tasks.'''
    with get_connection(db_path) as conn:
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        if row is None:
            raise ValueError(f"Task #{task_id} not found.")
        freq = row["frequency"]
        next_count = int(row["completed_count"]) + 1
        if freq in ("daily", "weekly"):
            delta_days = 1 if freq == "daily" else 7
            current_due = date.fromisoformat(row["due_date"])
            next_due = (current_due + timedelta(days=delta_days)).isoformat()
            conn.execute(
                "UPDATE tasks SET due_date = ?, completed_count = ?, status = 'PENDING' WHERE id = ?",
                (next_due, next_count, task_id),
            )
            action = f"rolled_forward_{freq}"
        else:
            conn.execute(
                "UPDATE tasks SET status = 'COMPLETED', completed_count = ? WHERE id = ?",
                (next_count, task_id),
            )
            action = "completed_once"
        updated = dict(conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone())
    return {"action": action, "task": updated}


def delete_task(task_id: int, db_path: Path = DB_PATH) -> dict[str, Any]:
    with get_connection(db_path) as conn:
        cur = conn.execute("DELETE FROM tasks WHERE id = ?", (task_id,))
        if cur.rowcount == 0:
            raise ValueError(f"Task #{task_id} not found.")
    return {"deleted_task_id": task_id}
            """.trimIndent()
        ),
        PythonTemplateFile(
            fileName = "mcp_server.py",
            badge = "MCP",
            description = "FastMCP server exposing read-only and mutating task tools with daily/weekly recurring task support.",
            code = """
from __future__ import annotations

import json
from typing import Literal

from mcp.server.fastmcp import FastMCP

import db

mcp = FastMCP("daypilot-tasks")
db.init_db()


@mcp.tool()
def list_tasks(
    status: Literal["PENDING", "COMPLETED"] | None = None,
    frequency: Literal["none", "daily", "weekly"] | None = None,
) -> str:
    '''Read-only: list tasks from SQLite, optionally filtered by status or recurrence frequency.'''
    tasks = db.list_tasks(status=status, frequency=frequency)
    return json.dumps({"count": len(tasks), "tasks": tasks}, indent=2)


@mcp.tool()
def list_recurring_tasks() -> str:
    '''Read-only: list all daily and weekly recurring tasks.'''
    daily = db.list_tasks(frequency="daily")
    weekly = db.list_tasks(frequency="weekly")
    return json.dumps(
        {"daily_count": len(daily), "weekly_count": len(weekly), "tasks": daily + weekly},
        indent=2,
    )


@mcp.tool()
def create_task(
    title: str,
    due_date: str | None = None,
    due_time: str = "09:00",
    priority: Literal["HIGH", "MEDIUM", "LOW"] = "MEDIUM",
    category: str = "Focus",
    frequency: Literal["none", "daily", "weekly"] = "none",
    notes: str = "",
) -> str:
    '''Mutating (requires approval): create a one-time or recurring (daily/weekly) task in SQLite.'''
    task = db.create_task(
        title=title,
        due_date=due_date,
        due_time=due_time,
        priority=priority,
        category=category,
        frequency=frequency,
        notes=notes,
    )
    return json.dumps({"created": task}, indent=2)


@mcp.tool()
def update_task(
    task_id: int,
    title: str | None = None,
    due_date: str | None = None,
    due_time: str | None = None,
    priority: Literal["HIGH", "MEDIUM", "LOW"] | None = None,
    category: str | None = None,
    frequency: Literal["none", "daily", "weekly"] | None = None,
    notes: str | None = None,
) -> str:
    '''Mutating (requires approval): update task details or change recurrence frequency.'''
    task = db.update_task(
        task_id=task_id,
        title=title,
        due_date=due_date,
        due_time=due_time,
        priority=priority,
        category=category,
        frequency=frequency,
        notes=notes,
    )
    return json.dumps({"updated": task}, indent=2)


@mcp.tool()
def complete_task(task_id: int) -> str:
    '''Mutating (requires approval): complete a task and roll daily (+1d) or weekly (+7d) tasks forward.'''
    result = db.complete_task(task_id=task_id)
    return json.dumps(result, indent=2)


@mcp.tool()
def delete_task(task_id: int) -> str:
    '''Mutating (requires approval): permanently delete a task by ID.'''
    result = db.delete_task(task_id=task_id)
    return json.dumps(result, indent=2)


if __name__ == "__main__":
    mcp.run(transport="stdio")
            """.trimIndent()
        ),
        PythonTemplateFile(
            fileName = "agent.py",
            badge = "OLLAMA",
            description = "Ollama tool-calling agent loop wired to mcp_server.py over stdio with an interactive human approval gate.",
            code = """
from __future__ import annotations

import asyncio
import json
import os
import sys
from datetime import date
from pathlib import Path
from typing import Any

import ollama
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client
from rich.console import Console
from rich.panel import Panel
from rich.prompt import Confirm, Prompt

MODEL_NAME = os.environ.get("OLLAMA_MODEL", "llama3.1")
READ_ONLY_TOOLS = {"list_tasks", "list_recurring_tasks"}
console = Console()


def mcp_tools_to_ollama(tools: list[Any]) -> list[dict[str, Any]]:
    converted = []
    for tool in tools:
        converted.append(
            {
                "type": "function",
                "function": {
                    "name": tool.name,
                    "description": tool.description or "",
                    "parameters": tool.inputSchema,
                },
            }
        )
    return converted


async def run_agent_loop() -> None:
    server_script = str(Path(__file__).parent / "mcp_server.py")
    server_params = StdioServerParameters(
        command=sys.executable,
        args=[server_script],
    )

    async with stdio_client(server_params) as (read_stream, write_stream):
        async with ClientSession(read_stream, write_stream) as session:
            await session.initialize()
            mcp_tool_list = (await session.list_tools()).tools
            ollama_tools = mcp_tools_to_ollama(mcp_tool_list)

            messages: list[dict[str, Any]] = [
                {
                    "role": "system",
                    "content": (
                        f"You are DayPilot, a personal AI daily life manager. Today is {date.today().isoformat()}. "
                        "Use MCP tools to inspect and manage SQLite tasks. "
                        "Set frequency to 'daily' or 'weekly' for recurring habits/routines, or 'none' for one-time tasks. "
                        "Mutating tool calls require explicit human approval."
                    ),
                }
            ]

            console.print(
                Panel.fit(
                    f"[bold teal]DayPilot Local Agent[/bold teal]\n"
                    f"Model: [cyan]{MODEL_NAME}[/cyan] · Tools: [green]{len(ollama_tools)} MCP tools loaded[/green]\n"
                    f"Type [bold]quit[/bold] to exit.",
                    border_style="cyan",
                )
            )

            while True:
                user_text = Prompt.ask("\n[bold]You[/bold]").strip()
                if user_text.lower() in {"quit", "exit", "q"}:
                    break
                if not user_text:
                    continue

                messages.append({"role": "user", "content": user_text})

                # Multi-step tool-calling loop until the model returns a final assistant message.
                for _step in range(6):
                    response = ollama.chat(
                        model=MODEL_NAME,
                        messages=messages,
                        tools=ollama_tools,
                    )
                    assistant_msg = response["message"]
                    messages.append(assistant_msg)

                    tool_calls = assistant_msg.get("tool_calls") or []
                    if not tool_calls:
                        console.print(
                            Panel(
                                assistant_msg.get("content", "(no reply)"),
                                title="DayPilot",
                                border_style="green",
                            )
                        )
                        break

                    for call in tool_calls:
                        fn = call["function"]
                        name: str = fn["name"]
                        args: dict[str, Any] = fn.get("arguments") or {}

                        if name in READ_ONLY_TOOLS:
                            approved = True
                            console.print(f"[dim]Auto-running read-only MCP tool: {name}({args})[/dim]")
                        else:
                            pretty_args = json.dumps(args, indent=2)
                            console.print(
                                Panel(
                                    f"[bold yellow]Tool:[/bold yellow] {name}\n[bold]Arguments:[/bold]\n{pretty_args}",
                                    title="Human Approval Required",
                                    border_style="yellow",
                                )
                            )
                            approved = Confirm.ask("Approve this SQLite mutation?", default=False)

                        if approved:
                            mcp_result = await session.call_tool(name, arguments=args)
                            text_parts = [
                                getattr(block, "text", str(block))
                                for block in mcp_result.content
                            ]
                            tool_output = "\n".join(text_parts)
                        else:
                            tool_output = json.dumps(
                                {"status": "rejected_by_human", "tool": name}
                            )

                        messages.append(
                            {
                                "role": "tool",
                                "name": name,
                                "content": tool_output,
                            }
                        )


def main() -> None:
    asyncio.run(run_agent_loop())


if __name__ == "__main__":
    main()
            """.trimIndent()
        ),
        PythonTemplateFile(
            fileName = "README.md",
            badge = "GUIDE",
            description = "Quickstart guide to run the local Ollama + MCP + SQLite recurring task manager.",
            code = """
# DayPilot — Single-Project Python AI Manager

A complete, runnable personal AI manager combining:
- **SQLite (`db.py`)** with a `frequency` column (`none`, `daily`, `weekly`) and automatic roll-forward on completion
- **MCP Server (`mcp_server.py`)** built with FastMCP over stdio
- **Ollama Agent Loop (`agent.py`)** with interactive `[y/N]` human approval before mutating SQLite

## Quickstart

```bash
# 1. Install dependencies (uv or pip)
python -m venv .venv && source .venv/bin/activate
pip install -e .

# 2. Ensure Ollama is running with a tool-capable model
ollama pull llama3.1

# 3. Launch the interactive agent loop
python agent.py
```

## Example Prompts

- `"Add a daily 7:30 AM morning run and a weekly Sunday grocery prep task."`
- `"Show all my recurring tasks."`
- `"Mark task 1 complete and tell me when it repeats next."`
- `"Switch task 3 from one-time to weekly."`
            """.trimIndent()
        )
    )

    fun exportFullBundle(): String = buildString {
        appendLine("# DayPilot — Runnable Python AI Manager Template")
        appendLine("# Files: pyproject.toml, db.py, mcp_server.py, agent.py, README.md")
        appendLine()
        files.forEach { file ->
            appendLine("================================================================")
            appendLine("FILE: ${file.fileName}")
            appendLine("================================================================")
            appendLine(file.code)
            appendLine()
        }
    }
}
