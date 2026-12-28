# Isolated `drop_only` Agent Client

For cloud agents (e.g., Gemini) or automation scripts that should leave finished documents on Plop's **From Agents** shelf without **ever** reading your jobs, tags, paystubs, or existing drops.

- Mint an `api` token with `["draft"]` scope and assign `agent_policies` mode `"drop_only"`.
- Plop atomically strips `read` and `write` scopes, returns `403` on `/mcp` and generic read routes, and returns `404` on all worker routes and `source_job_id` probes.
- Uses Python 3 standard library only — zero external dependencies.

## Usage

```bash
export PLOP_URL=https://plop.your-domain
export PLOP_DROP_TOKEN=your-drop-only-token
export PLOP_HOUSEHOLD=home

# Drop text from stdin
printf '# Japan Rail Notes\n\nSummary...\n' | ./agents/drop-only/plop_drop.py \
  --title "Japan Rail Comparison" \
  --summary "JR Pass vs regional tickets" \
  --stdin-name japan-rail.md

# Drop one or more local files (PDF, CSV, Markdown, images — up to 64 MiB each)
./agents/drop-only/plop_drop.py \
  --title "Q4 Tax Prep Checklist" \
  --summary "Generated checklist and spreadsheet" \
  --file checklist.pdf \
  --file items.csv
```
