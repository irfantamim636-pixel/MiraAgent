-- Mira Agent: run once in the Supabase SQL editor.
-- The app uses only the publishable/anon key; every rule below is enforced server side by RLS.

-- 1. Index of shared files: everyone reads, only the owner writes.
create table if not exists public.shared_files (
  id uuid primary key default gen_random_uuid(),
  owner uuid not null default auth.uid() references auth.users (id) on delete cascade,
  bucket text not null check (bucket in ('documents', 'skills', 'voice-models')),
  path text not null,
  name text not null check (char_length(name) <= 255),
  created_at timestamptz not null default now(),
  unique (bucket, path),
  check (split_part(path, '/', 1) = owner::text)
);
alter table public.shared_files enable row level security;

drop policy if exists "shared read" on public.shared_files;
create policy "shared read" on public.shared_files for select to anon, authenticated using (true);
drop policy if exists "owner insert" on public.shared_files;
create policy "owner insert" on public.shared_files for insert to authenticated with check ((select auth.uid()) = owner);
drop policy if exists "owner update" on public.shared_files;
create policy "owner update" on public.shared_files for update to authenticated
  using ((select auth.uid()) = owner) with check ((select auth.uid()) = owner);
drop policy if exists "owner delete" on public.shared_files;
create policy "owner delete" on public.shared_files for delete to authenticated using ((select auth.uid()) = owner);

-- 2. Private notes: strictly owner only, for reads and writes.
create table if not exists public.private_notes (
  id uuid primary key default gen_random_uuid(),
  owner uuid not null default auth.uid() references auth.users (id) on delete cascade,
  body text not null check (char_length(body) <= 20000),
  created_at timestamptz not null default now()
);
alter table public.private_notes enable row level security;
alter table public.private_notes force row level security;
revoke all on public.private_notes from anon;

drop policy if exists "notes owner select" on public.private_notes;
create policy "notes owner select" on public.private_notes for select to authenticated using ((select auth.uid()) = owner);
drop policy if exists "notes owner insert" on public.private_notes;
create policy "notes owner insert" on public.private_notes for insert to authenticated with check ((select auth.uid()) = owner);
drop policy if exists "notes owner update" on public.private_notes;
create policy "notes owner update" on public.private_notes for update to authenticated
  using ((select auth.uid()) = owner) with check ((select auth.uid()) = owner);
drop policy if exists "notes owner delete" on public.private_notes;
create policy "notes owner delete" on public.private_notes for delete to authenticated using ((select auth.uid()) = owner);

-- 3. Storage buckets (public download) with owner-folder write rules: <user id>/<file>.
insert into storage.buckets (id, name, public) values
  ('documents', 'documents', true), ('skills', 'skills', true), ('voice-models', 'voice-models', true)
on conflict (id) do update set public = true;

drop policy if exists "mira read" on storage.objects;
create policy "mira read" on storage.objects for select to anon, authenticated
  using (bucket_id in ('documents', 'skills', 'voice-models'));
drop policy if exists "mira insert" on storage.objects;
create policy "mira insert" on storage.objects for insert to authenticated
  with check (bucket_id in ('documents', 'skills', 'voice-models') and (storage.foldername(name))[1] = (select auth.uid())::text);
drop policy if exists "mira update" on storage.objects;
create policy "mira update" on storage.objects for update to authenticated
  using (bucket_id in ('documents', 'skills', 'voice-models') and (storage.foldername(name))[1] = (select auth.uid())::text)
  with check (bucket_id in ('documents', 'skills', 'voice-models') and (storage.foldername(name))[1] = (select auth.uid())::text);
drop policy if exists "mira delete" on storage.objects;
create policy "mira delete" on storage.objects for delete to authenticated
  using (bucket_id in ('documents', 'skills', 'voice-models') and (storage.foldername(name))[1] = (select auth.uid())::text);
