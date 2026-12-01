# PC-011: Admin order status updates

[US-004](requirements-v1.md) separates selecting a status from confirming a change.
Selecting, reviewing, and canceling must leave the stored quote, its history,
and customer notifications unchanged. Rush approval is a separate decision.

## Transition policy

| Saved status | Request NEW | Request IN_PROGRESS | Request READY | Request COMPLETED |
| --- | --- | --- | --- | --- |
| NEW | No change | Advance | Reject | Reject |
| IN_PROGRESS | Reject | No change | Advance | Reject |
| READY | Reject | Reject | No change | Advance |
| COMPLETED | Reject | Reject | Reject | No change |

The first implementation is a pure Java rule: classifying a transition
does not write to the database. A missing target is invalid.
READY is one stored status. Its customer-facing label depends on fulfillment:
Ready for Pickup, Ready for Mailing, or Ready for Delivery.

## Acceptance criteria for the backend

- Only an authenticated Admin can confirm a status update. Use the saved
  quote reference and the existing version shared with rush approvals.
- Reject a stale request that would change the current status. A repeat of an
  already applied change must not add another history row or notification.
- For a valid change, update the status and version, record the old and new
  statuses, actor, and time, and insert one pending customer notification in
  a single PostgreSQL transaction. Roll back all three writes on failure.
- Preserve the original rush request, rush approval, fee, and marketing choice.
- Deliver notifications after commit. Retrying email delivery must not
  change the order again. The Admin confirmation UI and email delivery
  worker are separate follow-ups.

## Verify the policy

From the repository root:

```bash
./mvnw -Dtest=OrderStatusTest test
```

This unit test exercises the transition rules without Spring or PostgreSQL.
It does not verify HTTP authorization, persistence, or notification delivery.

## Confirm a status change

Use `PATCH /api/admin/quotes/{referenceNumber}/status` only after an Admin
confirms a reviewed change. Obtain the current version from the existing Admin
quote lookup. This route uses the same Admin credentials and CSRF token/session
cookie as rush approval. The actor and recipient are taken from trusted server
data; the client provides only:

```json
{"targetStatus":"IN_PROGRESS","expectedVersion":0}
```

Example HTTP 200 response for a new test quote:

```json
{
  "referenceNumber": "00000000-0000-4000-8000-000000000001",
  "status": "IN_PROGRESS",
  "customerFacingStatus": "In Progress",
  "version": 1
}
```

An identical retry of an already applied change returns the current state
without a second write. A future version is always a conflict. A stale version
cannot apply a different change, including after a rush approval advanced it.

| HTTP status | Meaning |
| --- | --- |
| 400 | Invalid target, invalid version, malformed body, or unexpected field |
| 401 | Missing or invalid credentials on a request with a valid CSRF token |
| 403 | Missing or invalid CSRF token, or a user without the Admin role |
| 404 | Unknown quote reference |
| 409 | Version conflict or disallowed transition; reload the quote |

## Database and notification behavior

Migration V3 adds `quote_status_history` and `quote_status_notification_outbox`.
The service locks the quote in PostgreSQL until the transaction ends, checks
the version, then updates only its status and version. The history entry and
notification are identified by the same `(reference_number, new_version)`.
A rush update advances the version without creating a status history entry.

Each notification stores the recipient email, fulfillment method, and
customer-facing label at confirmation time. Its initial state is `PENDING`.
A reader in another transaction can see it only after commit. This is a
transactional order update, independent of marketing consent. A delivery
worker and email retries are separate work; this endpoint sends no email.

## Verify the backend

Start the Docker engine and run this from the repository root:

```bash
./mvnw clean verify
```

`AdminOrderStatusTests` uses MockMvc and its own Testcontainers PostgreSQL
database. It checks the lifecycle, access control, invalid inputs, shared
versions, concurrent retries, and a failed outbox insert. The rollback test
adds a temporary constraint only inside this test container.

## Inspect one test quote

After exercising the running API, use psql in the local development database
to inspect your new test quote. First set the reference in psql, replacing
the example value with the reference from the test quote:

```sql
\set quote_reference '00000000-0000-4000-8000-000000000001'

SELECT status, version, rush_requested, rush_approved
FROM quote_requests WHERE reference_number = :'quote_reference'::uuid;

SELECT old_status, new_status, actor, old_version, new_version, changed_at
FROM quote_status_history
WHERE reference_number = :'quote_reference'::uuid ORDER BY new_version;

SELECT customer_status_label, delivery_status, new_version
FROM quote_status_notification_outbox
WHERE reference_number = :'quote_reference'::uuid ORDER BY new_version;
```
