-- 한바퀴(가칭) 엽서 여행 앱 시험판: Supabase 데이터베이스
-- Supabase SQL Editor에 통째로 붙여 넣고 실행한다. 여러 번 실행해도 된다.
-- 표는 앱에서 직접 읽거나 쓰지 못하고(RLS), 아래 함수로만 다룬다.

create table if not exists profiles (
  id uuid primary key references auth.users on delete cascade,
  nickname text not null check (char_length(nickname) between 1 and 12),
  region text not null,
  score int not null default 0,
  created_at timestamptz not null default now()
);

create table if not exists postcards (
  id uuid primary key default gen_random_uuid(),
  owner uuid not null references profiles on delete cascade,
  kind text not null check (kind in ('cheer', 'happy', 'question')),
  body text not null check (char_length(body) between 1 and 200),
  created_at timestamptz not null default now(),
  holder uuid references profiles on delete set null,
  held_until timestamptz,
  returned_at timestamptz,
  opened_at timestamptz
);
create index if not exists postcards_open on postcards (returned_at, held_until);

create table if not exists visits (
  postcard_id uuid references postcards on delete cascade,
  user_id uuid references profiles on delete cascade,
  region text not null,
  action text not null default 'read' check (action in ('read', 'commented', 'passed')),
  created_at timestamptz not null default now(),
  primary key (postcard_id, user_id)
);

create table if not exists comments (
  id uuid primary key default gen_random_uuid(),
  postcard_id uuid not null references postcards on delete cascade,
  author uuid references profiles on delete set null,
  region text not null,
  body text not null check (char_length(body) between 1 and 80),
  created_at timestamptz not null default now(),
  hidden boolean not null default false,
  report_count int not null default 0
);

create table if not exists reports (
  comment_id uuid references comments on delete cascade,
  reporter uuid references profiles on delete cascade,
  created_at timestamptz not null default now(),
  primary key (comment_id, reporter)
);

alter table profiles enable row level security;
alter table postcards enable row level security;
alter table visits enable row level security;
alter table comments enable row level security;
alter table reports enable row level security;

-- 규칙 값: 채울 코멘트 6개, 한 사람 30분, 24시간 뒤 반송, 하루 받는 엽서 5장, 동시에 여행 중인 내 엽서 3장
create or replace function _finalize() returns void language sql security definer set search_path = public as $$
  update postcards p set returned_at = now(), holder = null, held_until = null
  where p.returned_at is null
    and ((select count(*) from comments c where c.postcard_id = p.id) >= 6
         or p.created_at < now() - interval '24 hours');
$$;

create or replace function join_app(p_nickname text, p_region text) returns json language plpgsql security definer set search_path = public as $$
begin
  if auth.uid() is null then raise exception 'not_signed_in'; end if;
  insert into profiles (id, nickname, region) values (auth.uid(), trim(p_nickname), p_region)
  on conflict (id) do update set nickname = excluded.nickname, region = excluded.region;
  return (select row_to_json(x) from (select nickname, region, score from profiles where id = auth.uid()) x);
end $$;

create or replace function me() returns json language sql security definer set search_path = public as $$
  select row_to_json(x) from (select nickname, region, score from profiles where id = auth.uid()) x;
$$;

create or replace function send_postcard(p_kind text, p_body text) returns uuid language plpgsql security definer set search_path = public as $$
declare v_id uuid;
begin
  if not exists (select 1 from profiles where id = auth.uid()) then raise exception 'no_profile'; end if;
  perform _finalize();
  if (select count(*) from postcards where owner = auth.uid() and returned_at is null) >= 3 then
    raise exception 'too_many_traveling';
  end if;
  insert into postcards (owner, kind, body) values (auth.uid(), p_kind, trim(p_body)) returning id into v_id;
  return v_id;
end $$;

create or replace function _card_for_holder(p_id uuid) returns json language sql security definer set search_path = public as $$
  select json_build_object(
    'id', p.id, 'kind', p.kind, 'body', p.body, 'created_at', p.created_at, 'held_until', p.held_until,
    'from', (select region from profiles where id = p.owner),
    'comments', coalesce((select json_agg(json_build_object('body', c.body, 'region', c.region) order by c.created_at)
                          from comments c where c.postcard_id = p.id and not c.hidden), '[]'::json))
  from postcards p where p.id = p_id;
$$;

create or replace function claim_next() returns json language plpgsql security definer set search_path = public as $$
declare v_me uuid := auth.uid(); v_region text; v_id uuid;
begin
  select region into v_region from profiles where id = v_me;
  if v_region is null then raise exception 'no_profile'; end if;
  perform _finalize();
  -- 이미 들고 있는 엽서가 있으면 그것
  select id into v_id from postcards where holder = v_me and held_until > now() and returned_at is null limit 1;
  if v_id is not null then return json_build_object('card', _card_for_holder(v_id)); end if;
  if (select count(*) from visits where user_id = v_me and created_at > now() - interval '24 hours') >= 5 then
    return json_build_object('limit', true);
  end if;
  select p.id into v_id from postcards p join profiles o on o.id = p.owner
  where p.returned_at is null and p.owner <> v_me
    and (p.holder is null or p.held_until < now())
    and not exists (select 1 from visits v where v.postcard_id = p.id and v.user_id = v_me)
  order by o.score desc, p.created_at asc
  limit 1 for update of p skip locked;
  if v_id is null then return json_build_object('empty', true); end if;
  update postcards set holder = v_me, held_until = now() + interval '30 minutes' where id = v_id;
  insert into visits (postcard_id, user_id, region) values (v_id, v_me, v_region) on conflict do nothing;
  return json_build_object('card', _card_for_holder(v_id));
end $$;

create or replace function comment_postcard(p_id uuid, p_body text) returns void language plpgsql security definer set search_path = public as $$
declare v_me uuid := auth.uid();
begin
  if not exists (select 1 from postcards where id = p_id and holder = v_me and held_until > now() and returned_at is null) then
    raise exception 'not_holding';
  end if;
  insert into comments (postcard_id, author, region, body)
    values (p_id, v_me, (select region from profiles where id = v_me), trim(p_body));
  update visits set action = 'commented' where postcard_id = p_id and user_id = v_me;
  update postcards set holder = null, held_until = null where id = p_id;
  update profiles set score = score + 1 where id = v_me;
  perform _finalize();
end $$;

create or replace function pass_postcard(p_id uuid) returns void language plpgsql security definer set search_path = public as $$
begin
  update visits set action = 'passed' where postcard_id = p_id and user_id = auth.uid();
  update postcards set holder = null, held_until = null where id = p_id and holder = auth.uid();
end $$;

-- 내 엽서들: 여행 경로와 읽은 수는 늘 보이고, 코멘트 내용은 돌아온 뒤에만
create or replace function my_postcards() returns json language plpgsql security definer set search_path = public as $$
begin
  perform _finalize();
  return coalesce((select json_agg(x order by x.created_at desc) from (
    select p.id, p.kind, p.body, p.created_at, p.returned_at, p.opened_at,
      p.created_at + interval '24 hours' as returns_by,
      (select count(*) from visits v where v.postcard_id = p.id) as reads,
      (select count(*) from comments c where c.postcard_id = p.id) as comment_count,
      coalesce((select json_agg(v.region order by v.created_at) from visits v where v.postcard_id = p.id), '[]'::json) as path,
      case when p.returned_at is not null then coalesce((select json_agg(json_build_object(
          'id', c.id, 'body', c.body, 'region', c.region, 'hidden', c.hidden) order by c.created_at)
        from comments c where c.postcard_id = p.id), '[]'::json) end as comments
    from postcards p where p.owner = auth.uid()) x), '[]'::json);
end $$;

create or replace function open_postcard(p_id uuid) returns void language sql security definer set search_path = public as $$
  update postcards set opened_at = coalesce(opened_at, now()) where id = p_id and owner = auth.uid() and returned_at is not null;
$$;

create or replace function hide_comment(p_comment uuid, p_hidden boolean) returns void language sql security definer set search_path = public as $$
  update comments c set hidden = p_hidden
  where c.id = p_comment and exists (select 1 from postcards p where p.id = c.postcard_id and p.owner = auth.uid());
$$;

create or replace function report_comment(p_comment uuid) returns void language plpgsql security definer set search_path = public as $$
begin
  insert into reports (comment_id, reporter) values (p_comment, auth.uid()) on conflict do nothing;
  update comments set report_count = (select count(*) from reports r where r.comment_id = p_comment),
    hidden = hidden or (select count(*) from reports r where r.comment_id = p_comment) >= 3
  where id = p_comment;
end $$;

-- 앱(로그인한 사람)만 함수를 부를 수 있게
revoke all on function _finalize(), _card_for_holder(uuid) from public, anon, authenticated;
revoke all on function join_app(text, text), me(), send_postcard(text, text), claim_next(), comment_postcard(uuid, text),
  pass_postcard(uuid), my_postcards(), open_postcard(uuid), hide_comment(uuid, boolean), report_comment(uuid) from public, anon;
grant execute on function join_app(text, text), me(), send_postcard(text, text), claim_next(), comment_postcard(uuid, text),
  pass_postcard(uuid), my_postcards(), open_postcard(uuid), hide_comment(uuid, boolean), report_comment(uuid) to authenticated;
