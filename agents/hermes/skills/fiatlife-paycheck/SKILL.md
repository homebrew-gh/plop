---
name: fiatlife-paycheck
description: "Parse a paystub from a Plop #paycheck job, verify cent-exact sums, submit a FiatLife paycheck draft, attach the paystub, and mark needs_review."
version: 0.1.0
license: MIT
platforms: [linux, macos]
metadata:
  hermes:
    tags: [plop, fiatlife, paycheck, finance]
---

# FiatLife Paycheck Drafts

Use when a claimed Plop job has `skill_hint: "fiatlife-paycheck"`. Hermes uses its **own** FiatLife `draft`-scoped key (`FIATLIFE_TOKEN`) — Plop never holds FiatLife keys.

## Tools

- `mcp_fiatlife_submit_paycheck`
- `scripts/attach_paystub.py` — uploads the paystub PDF/image using `FIATLIFE_URL` and `FIATLIFE_TOKEN`
- `mcp_plop_complete_job` (from `plop-worker`)

## Workflow

1. Inspect the downloaded paystub PDF/image carefully. Use **this pay period** figures only — never year-to-date totals, and never guess an unreadable number.
2. Check cent-exact arithmetic before submitting:
   - `sum(earnings.amount) == gross_pay`
   - `gross_pay - sum(taxes.amount) - sum(pre_tax_deductions.amount) - sum(post_tax_deductions.amount) == net_pay`
   - `employer_contributions` count toward neither `gross_pay` nor `net_pay`.
   - If the paystub adds a post-tax reimbursement, include it in `earnings` and `gross_pay`.
   - If it lists imputed pay (e.g., imputed life insurance), include it in both `earnings` and `post_tax_deductions`.
   - Use decimal strings with two decimals (e.g., `"3400.00"`). Reversals/corrections are negative.
3. Use FiatLife's standard labels where they match:
   - Earnings: `Regular`, `Overtime`, `Bonus`, `Commission`, `Holiday`, `PTO`, `Tips`, `Reimbursement` (include `hours` on earnings lines when printed).
   - Taxes: `Federal income tax`, `State income tax`, `Social Security`, `Medicare`, `Local tax`.
   - Pre-tax / post-tax deductions: e.g., `401(k)`, `Health insurance`, `HSA`, `Roth 401(k)`.
4. Call `mcp_fiatlife_submit_paycheck` with `household`, `pay_date` (actual payday `YYYY-MM-DD`, not period end), `gross_pay`, `net_pay`, `earnings`, `taxes`, `pre_tax_deductions`, `post_tax_deductions`, `employer_contributions`, `notes` (pay period dates), and `message` (anything uncertain or anomalous).
   - If FiatLife refuses with a cent-mismatch error, re-read the paystub and fix the misread line. Never invent a balancing plug.
5. Attach the original paystub file to the returned `attach_paystub.path`:
   ```bash
   scripts/attach_paystub.py "<attach_paystub.path>" "<local_paystub_path>" --name "<original_filename>"
   ```
6. Note any `already_logged` or `already_waiting` entries returned by FiatLife so the user sees duplicate-payday warnings.
7. Complete the Plop job with `mcp_plop_complete_job`:
   - `status: "needs_review"`
   - `result_summary`: short summary (pay date, net pay, duplicate warning if any, and anomalies flagged)
   - `target_app: "fiatlife"`
   - `target_ref: "fiatlife:draft:<draft_id>"`
   - `target_path: "/paychecks/review"`

## Safety

- Never approve or log a paycheck automatically; human review lives in FiatLife.
- If a number is illegible or sums still cannot reconcile, stop and call `mcp_plop_complete_job` with `status: "failed"` and a brief explanation (no raw SSN or account numbers).
