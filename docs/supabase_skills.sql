-- KODOS Tablet skill sync (NOT APPLIED). Review before running against the kodosspace Supabase project.
-- Stores only reusable, privacy-checked skill JSON (the app already rejects emails / long numbers / personal text before saving).
create table if not exists public.kodos_skills (
  id          uuid primary key default gen_random_uuid(),
  owner       uuid not null references auth.users(id) on delete cascade,
  package     text not null,
  skill_id    text not null,           -- e.g. youtube.search_and_play
  version     int  not null default 1,
  content     jsonb not null,          -- the skill JSON exactly as stored on the tablet (verified flags are re-computed locally)
  updated_at  timestamptz not null default now(),
  unique (owner, package, skill_id)
);
alter table public.kodos_skills enable row level security;
create policy "own skills read"  on public.kodos_skills for select using (owner = auth.uid());
create policy "own skills write" on public.kodos_skills for insert with check (owner = auth.uid());
create policy "own skills upd"   on public.kodos_skills for update using (owner = auth.uid());
