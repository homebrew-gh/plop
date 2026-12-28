---
name: cypherlog-warranty
description: "Extract warranty and product info from a Plop #warranty job, search CypherLog for an existing item, create item/warranty drafts, and mark needs_review."
version: 0.1.0
license: MIT
platforms: [linux, macos]
metadata:
  hermes:
    tags: [plop, cypherlog, warranty, home]
---

# CypherLog Warranty Drafts

Use when a claimed Plop job has `skill_hint: "cypherlog-warranty"`. Hermes uses its **own** CypherLog key (`CYPHERLOG_TOKEN`) — Plop never holds CypherLog keys.

## Tools

- `mcp_cypherlog_search`
- `mcp_cypherlog_list_records`
- `mcp_cypherlog_create_draft`
- `mcp_plop_drop_document` and `mcp_plop_complete_job` (from `plop-worker`)

## Workflow

1. Read the downloaded warranty card/receipt (PDF or photo). Extract:
   - **Item fields:** `name`, `category` (`appliance`, `equipment`, `tool`, `electronics`, `furniture`, or `other`), `manufacturer`, `model_number`, `serial_number`, `purchase_date` (`YYYY-MM-DD`), `price_amount`, `currency`.
   - **Warranty fields:** `name`, `warranty_type`, `description`, `covered_item_name`, `provider_name`, `purchase_date`, `purchase_price_amount`, `currency`, `start_date`, `end_date`, `length_value`, `length_unit` (`weeks`, `months`, or `years`), `is_lifetime`, `is_registered`, `registration_date`, `registration_number`, `notes`.
   - **Schema constraint:** if `is_lifetime` is `true`, `end_date` **must** be omitted / `null`.
2. Search CypherLog first with `mcp_cypherlog_search` or `mcp_cypherlog_list_records(household, type="item")` to check whether the covered item already exists.
3. If no matching item exists, submit an `item` draft via `mcp_cypherlog_create_draft(household, record_type="item", content={...}, note="From Plop #warranty job")`.
4. Submit a `warranty` draft via `mcp_cypherlog_create_draft(household, record_type="warranty", content={...}, note=...)`.
   - If an existing item matched, also submit a link draft (`record_type: "link"`) with relation `covers`, or reference the existing item ID clearly in the draft note.
5. Optionally save a clean Markdown summary of extracted serial numbers, coverage dates, and claim contacts via `mcp_plop_drop_document` with `source_job_id: job_id` so the user can view it straight inside Plop Job Detail.
6. Complete the Plop job with `mcp_plop_complete_job`:
   - `status: "needs_review"`
   - `result_summary`: product, model/serial summary, warranty end date (or lifetime), and whether a new item draft was also proposed
   - `target_app: "cypherlog"`
   - `target_ref: "cypherlog:draft:<warranty_draft_id>"`
   - `target_path: "/drafts"`

## Safety

- Never auto-apply drafts in CypherLog; approval lives in CypherLog.
- Never invent serial numbers, dates, or coverage terms that aren't legible — leave uncertain fields blank and flag them in the draft `note`.
