-- Denetim kaydı (ADR-0088): müşteri dışı kullanıcıların değiştirici işlemleri. Satır iş işlemiyle aynı transaction'da
-- yazılır: işlem geri alınırsa satır da yoktur. Kuralın reddettiği deneme ayrı bir transaction'da 'failure' olarak
-- kalır. Platformun migration'ı: veritabanı olan her servisin kendi şemasında.
--
-- Yalnızca eklenir. Uygulamanın rolü satırı değiştiremez ve silemez (REVOKE); şemanın sahibi de tetikleyiciye takılır:
-- yanlış bir göç ya da elle SQL kaydı bozamaz. Saklama yıllar: temizlik işi yok, gerekince tetikleyiciyi bilerek
-- kapatan bir göçle yapılır.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V6__...).
create table audit_event (
    -- Yazılış sırası; değeri veritabanı verir.
    id           bigint generated always as identity primary key,
    -- Transaction'ın başladığı an (now()): aynı işin satırları aynı anı taşır.
    occurred_at  timestamptz  not null default now(),
    -- Kim: token'daki kullanıcı (sub), adı ve o anki rolleri (virgülle, sıralı). Ad sonradan değişse de o günkü kalır.
    actor_id     uuid         not null,
    actor_name   varchar(255) not null,
    actor_roles  varchar(255) not null,
    -- Ne: <hedef>.<fiil> (event.publish, error-message.put).
    action       varchar(100) not null,
    -- Neye: hedefin türü ve kimliği. Oluşturma reddedildiyse kimlik yoktur.
    target_type  varchar(100) not null,
    target_id    varchar(255),
    -- Sonuç, logdaki event.outcome'ın kelimesiyle (ADR-0060). Reddedildiyse neden: hata kodu.
    outcome      varchar(7)   not null check (outcome in ('success', 'failure')),
    error_code   varchar(20),
    -- Önce ve sonra: yalnızca başarılı işlemde, use case'in seçtiği alanlar.
    before_state jsonb,
    after_state  jsonb,
    -- İsteğin izi: kayıttan trace'e ve loglara geçilir.
    trace_id     varchar(32),
    check ((outcome = 'failure') = (error_code is not null)),
    check (outcome = 'success' or (before_state is null and after_state is null))
);

-- Bir hedefin geçmişi (backoffice, step-14.11) ve bir kullanıcının yaptıkları.
create index audit_event_target_idx on audit_event (target_type, target_id, occurred_at);
create index audit_event_actor_idx on audit_event (actor_id, occurred_at);

-- Varsayılan yetkiler (hazırlık betiği) uygulamaya UPDATE ve DELETE de verir; bu tabloda geri alınır.
revoke update, delete, truncate on audit_event from "${application_role}";

create function audit_event_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'audit_event is append-only: % is not allowed', tg_op using errcode = 'insufficient_privilege';
end
$$;

create trigger audit_event_no_change before update or delete on audit_event
    for each row execute function audit_event_append_only();

create trigger audit_event_no_truncate before truncate on audit_event
    for each statement execute function audit_event_append_only();
