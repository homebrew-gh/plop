//! App consistency checks invoked by `plop check`.

use rusqlite::Connection;

use homebrew_server::State;

pub fn integrity(_st: &State, c: &Connection) -> rusqlite::Result<Vec<String>> {
    let mut out = Vec::new();

    for (table, col) in [("job_files", "job_files"), ("drop_files", "drop_files")] {
        let _ = col;
        let sql = format!(
            "SELECT id, sha256 FROM {table} WHERE sha256 NOT IN (SELECT sha256 FROM files) ORDER BY id"
        );
        let mut st = c.prepare(&sql)?;
        let rows = st
            .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        for (id, sha) in rows {
            out.push(format!("{table} {id}: missing file blob {sha}"));
        }
    }

    {
        let mut st = c.prepare(
            "SELECT w.id, w.credential_id FROM agent_webhooks w
             LEFT JOIN credentials c ON c.id = w.credential_id AND c.kind = 'plop_webhook'
             WHERE c.id IS NULL ORDER BY w.id",
        )?;
        let rows = st
            .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        for (id, cid) in rows {
            out.push(format!("agent_webhooks {id}: missing plop_webhook credential {cid}"));
        }
    }

    {
        let mut st = c.prepare(
            "SELECT p.token_id, t.scopes_json FROM agent_policies p
             JOIN auth_tokens t ON t.id = p.token_id
             WHERE p.mode = 'drop_only' AND t.scopes_json <> '[\"draft\"]'
             ORDER BY p.token_id",
        )?;
        let rows = st
            .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        for (tid, scopes) in rows {
            out.push(format!("agent_policies {tid}: drop_only token has unexpected scopes {scopes}"));
        }
    }

    Ok(out)
}
