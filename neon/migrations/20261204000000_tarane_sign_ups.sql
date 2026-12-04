-- Who signs in to Tarane with Google: one row per Google account, updated on each sign-in.
-- Applied to the Neon project "tarane" (database neondb), served by its Data API.
-- Names are prefixed with tarane_ so the table can share a database with other apps.

create table public.tarane_sign_ups (
    email text primary key check (length(email) <= 320 and email ~ '^[^@\s]+@[^@\s]+$'),
    name text check (length(name) <= 200),
    handle text check (length(handle) <= 100),
    app_version text check (length(app_version) <= 40),
    first_signed_in timestamptz not null default now(),
    last_signed_in timestamptz not null default now(),
    sign_ins integer not null default 1
);

-- The app signs its requests with an anonymous Neon Auth token (the Data API's anonymous
-- role). That role can neither read nor write the table: it can only call the function
-- below, which records one sign-in.
alter table public.tarane_sign_ups enable row level security;
revoke all on public.tarane_sign_ups from public;

create function public.tarane_record_sign_in(
    p_email text, p_name text, p_handle text, p_app_version text
) returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
    insert into public.tarane_sign_ups as s (email, name, handle, app_version)
    values (lower(trim(p_email)), left(p_name, 200), left(p_handle, 100), left(p_app_version, 40))
    on conflict (email) do update set
        name = coalesce(excluded.name, s.name),
        handle = coalesce(excluded.handle, s.handle),
        app_version = coalesce(excluded.app_version, s.app_version),
        last_signed_in = now(),
        sign_ins = s.sign_ins + 1;
end;
$$;

revoke execute on function public.tarane_record_sign_in(text, text, text, text) from public;
grant usage on schema public to anonymous;
grant execute on function public.tarane_record_sign_in(text, text, text, text) to anonymous;
