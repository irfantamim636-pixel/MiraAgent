# Supabase setup (optional cloud features)

1. Create a Supabase project.
2. Open **SQL Editor**, paste all of [`supabase/schema.sql`](../supabase/schema.sql) and run it.
3. Under **Authentication > Providers**, keep Email enabled.
4. In Mira: **Settings > Connectors & AI > Supabase cloud**. Enter the Project URL and the **publishable (anon)** key.
   Mira rejects `service_role` and `sb_secret_` keys.
5. **Files > Cloud files** to sign up or sign in.

## Access rules enforced by the SQL

| Data | Read | Insert / update / delete |
|---|---|---|
| `documents`, `skills`, `voice-models` buckets and `shared_files` | Everyone, including signed-out users | Owner only (files live under `<user id>/`) |
| `private_notes` | Owner only | Owner only |

Anything uploaded to the three shared buckets is **public**. Do not upload private documents or your own voice samples there.

## Verify the rules

Sign in as user A, add a private note and upload a file. Sign in as user B: the note must not appear,
the file must be downloadable, and there must be no Delete button for it.
