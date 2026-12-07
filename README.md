# qits-toggles

The platform's feature toggles (epic qits-2542), deployed as the application `qits-toggles` at
`https://toggles.qits.<domain>/toggles`.

- **Declared, never created.** A toggle exists only by its declaration in this repository's code
  and ships with its release. Nothing creates a toggle at run time, and a declaration removed from
  the code removes the toggle at the next startup.
- **Evaluated once per call chain.** `GET /toggles/api/toggle/{slug}/boolean` answers `true` or
  `false`. The first evaluation for (toggle, origin trace id) is frozen, so every hop of one call
  chain sees the same answer, whatever the rules say by then. A freeze is kept for one hour. The
  origin trace id and the on-behalf-of user come from the chain context of
  qits-integrations-quarkus-javalib (`X-Qits-Origin-Trace-Id`, `X-Qits-On-Behalf-Of`).
- **Rules.** An ordered rule list per toggle, the first match deciding: USER (the subject is in a
  set), TIME (now is at or after an instant), and the one STATIC rule, always last. Every rule
  carries the value it answers.
- **Configured from qits-landing's root Toggles section** by `qits:admin` and the delivery desk
  (`qits:desk-admin`). Every authenticated caller may evaluate and read.
- **Retired by GC.** A consumer of a toggle declares a consumer pact for its evaluation path; a
  toggle no deployed consumer's pact has used for about three days gets a maintenance ticket,
  "remove toggle `<slug>`".

## Access

Every door under `/toggles/api` takes a bearer: an anonymous request answers 401 before any door is
matched (`quarkus.http.auth.permission.authenticated`). Health is at `/toggles/q/health/ready`.

## Evaluating a toggle

`GET /toggles/api/toggle/{slug}/boolean` (`getToggleBoolean`) answers a JSON `true` or `false` to
any bearer. An undeclared slug answers 400 naming it, and a type segment other than `boolean` has no
route.

1. **The chain** is the request's `ChainContext` (qits-integrations-quarkus-javalib): its origin
   trace id and whom it acts for. The library has already applied its rule: only a plain service
   client's `X-Qits-Origin-Trace-Id` and `X-Qits-On-Behalf-Of` count. A person or an agent always
   starts its own chain at its own trace id and speaks for its own bearer, whatever headers it sends.
2. **A frozen answer wins.** When (slug, origin trace id) has a freeze, that is the answer.
3. **Otherwise the rules are walked in order** (`RuleWalk`), with the subject = the chain's
   on-behalf-of user, else the caller's own `sub`.
4. **The answer is frozen** with `insert … on conflict do nothing`, and the row that stands is
   answered, so two replicas racing on one chain agree.

`FreezePurge` drops freezes older than `qits.toggles.freeze-ttl` (1h) every minute, on every
replica; the delete is idempotent.

**A consumer** calls it like any peer, through a small REST-client interface with its own service
bearer. The integrations library stamps both chain headers on every outgoing call, so no call site
sets them. The consumer declares a pact on its toggle's concrete path, which is how the retirement
run knows the toggle is still used. Golden-master state: `toggle <slug> is declared`, param `slug`.

## Retiring a toggle

`POST /toggles/api/retirement/runs?dryRun=` (`runToggleRetirement`, `qits:system` only) is called
by qits-orchestrator's `gc` step `toggles-retirement`. A run does the following (`RetirementRun`):

1. **Reads** qits-maintenance's `GET /maintenance/api/deployed-pacts/interactions?provider=qits-toggles-service`.
   If that read fails, the run answers 502 and files nothing, so a broken read never retires a
   toggle.
2. **Records use.** Every declared slug that an evaluation interaction names gets
   `toggle_usage.last_used_at = now`. The slug comes from the interaction's concrete path
   `/toggles/api/toggle/<slug>/boolean`, or else from its provider state's `slug` param. Pacts on the
   configuration doors (landing's) keep nothing alive.
3. **Files removal tickets.** A declared toggle is unused when neither a deployed pact has used it
   nor it was declared within `qits.toggles.retire-after` (3d). Such a toggle gets one MAINTENANCE
   ticket "remove toggle `<slug>`" in project `qits.toggles.retire.project` (`qits`), through
   qits-projects' `POST /projects/api/work`. The ticket is held in `toggle_usage.removal_ticket`:
   - while it is open, no second ticket is filed;
   - one that somebody closed is not filed again;
   - one that qits-projects no longer has is filed anew.
4. **Drops tickets that are no longer needed.** When a toggle is used again while its ticket is
   open, the ticket gets a comment and is moved to DROPPED/OBSOLETE.

A dry run reads and decides the same way and writes nothing. The report lists what was used, filed,
kept (`USED`, `RECENT`, `TICKET_OPEN`, `TICKET_CLOSED`), dropped and failed.

The list and read doors show each toggle's `lastUsedAt` and `removalTicket`. Golden-master state
with both set: `a toggle has an open removal ticket, asked by an admin`, param `slug`.

## Direct ingress (qits-3260)

`toggles.qits.<domain>` is served by the private edge today. With `qits-ingress-core` the service
takes its callers itself, so the edge can leave. Two switches, one release each:

| `deployments.yml` | What happens |
| --- | --- |
| no `tls` key | Plain HTTP on 8080 behind the edge, no gate. |
| `tls: wildcard` (now) | The deployer hands over the platform certificate. At run time the library turns on TLS on 443 (`certificate_reload: restart`), the gate on 8080 and 443, CORS, 421 for a TLS request to another name, and a 5 s shutdown delay. The edge still owns the name and proxies to 8080 with a bearer, which the gate accepts. |
| `tls: wildcard` and `ingress: direct` | The cutover: qits-dns points the name at the service. Nothing changes inside it. |

**The gate** accepts a `qits-platform` JWT, a `qits_tok_` (as a bearer or a Basic password,
introspected at idp with this service's own idp client), `Basic oauth2:<JWT>` and a Basic client id
and secret. The routes always see `Authorization: Bearer <JWT>`, so `@RolesAllowed` judges as
before. Without a credential only `/toggles/q/health/*` answers, and the paths below; anything else is
401. If idp cannot be reached, the answer is 503. Inbound `X-Qits-*` headers are dropped unless the
caller holds a `qits:system` JWT.

**No anonymous path and no session path.** Toggles declares no `api-docs`, so no page is opened with the
session cookie alone.

**What the native image resolves.** A native image reads `application.properties` (and
`META-INF/microprofile-config.properties`) at ordinal 0; the JVM build at 250. A line there for one
of the library's keys could hold in every test and not ship. `NativeConfigResolutionTest` resolves
the configuration the way the native image does and fails on such a line.

**Every caller, proven on 8080 and 443** (`ingress/IngressCallersTest`), in the credential form its
code sends:

| Caller | Credential | What the test does |
| --- | --- | --- |
| qits-workspaces-goservice's drain (`internal/drain/toggle.go`) | its client-credentials JWT (`qits:system`) | `GET /toggles/api/toggle/workspaces-go/boolean` answers 200. It reads any other answer as "off", so a wrong 401 would turn the drain off without an error. |
| qits-orchestrator's gc retirement step | `qits:system` JWT | `POST /toggles/api/retirement/runs` passes the gate; a person's JWT gets the route's 403 |
| The landing app (`toggles.operations.ts`) | a person's JWT, from the landing origin | CORS preflight and the toggle list |
| The `qits` CLI and its MCP service (`TogglesApi`) | a person's JWT; a `qits_tok_` in a container | the toggle list |
| The deployer's probe | none | `/toggles/q/health/ready`; everything else is 401 |

The gate's idp calls are in the idp pact, made by the library's own `IdpCalls` in
`IngressIdpPactTest`.

**Revert:** delete `tls: wildcard`, or set `QITS_INGRESS_TLS_ENABLED=false` with `qits deployments
settings set` and deploy again.

## Layout

- `domain/` — the `toggles` datasource and its Flyway lineage (`db/toggles/migration`, schema
  `toggles`), and the stores over it, plain JDBC.
- `service/` — the deployable: health and the API under `/toggles/api`.
- `golden-masters/` — the provider golden masters, published as
  `eu.wohlben.qits:qits-toggles-golden-masters` and `@qits/toggles-golden-masters`.
- `docs/openapi.yml` — the API document, published as `@apidocs/qits-toggles`.

## Building

`./mvnw verify` on a clone of this repository alone: the store is a real postgres spawned by the
suite (zonky), so no docker is needed. `./mvnw verify -DskipITs=false` also runs the userflow
catalogue against the packaged service.
