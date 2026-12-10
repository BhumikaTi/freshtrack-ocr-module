# Shared inventory

The Android app supports one household per signed-in account, plus a separate
personal inventory. Guests keep their personal inventory and must log in to share.
Existing personal items are never moved automatically.

## Server setup

Applied to project `eojppscdagnfhrytfhbu` on 2026-12-10. Live metadata checks
confirmed all four authenticated household operations, blocked anonymous calls,
blocked direct API household/membership writes, two enabled inventory guards, and
RLS enabled on all five application tables. All five deployed function bodies
match this migration (ignoring whitespace), with the intended execution modes and
empty search paths. Real-account, two-device functional testing is still pending.

Review `migrations/202612100001_household_operations.sql` before applying it to the
FreshTrack Supabase project. It expects the existing UUID-based `households` and
`household_members` tables and nullable `household_id` columns on `products` and
`shopping_items`. Their existing RLS SELECT/INSERT/UPDATE/DELETE policies remain.

The migration adds atomic create/join/manage functions and a member-name lookup.
It revokes direct household and membership writes from API users: all membership
changes must pass server-side invite and role checks. The current membership INSERT
policy only checks `user_id = auth.uid()`, so it must not remain usable directly.
Inventory update triggers prevent an API user from changing a record's author or
moving an existing shared record into another inventory. No inventory is moved or
deleted by applying this migration. The delete-household function only runs when
an owner explicitly requests it, and tombstones shared items before removing the
household. API functions require authentication; they never accept a caller user ID.

The migration runs in one transaction. It stops if existing data has duplicate
household memberships for one user or case-insensitive duplicate invite codes.
Review those records rather than deleting or silently choosing a membership.

## App behavior

- Profile → Our Home: create/join, copy/share invite, view members, refresh, leave.
- Owners can rename, rotate the invite code, remove members, transfer ownership
  or delete the household. Transfer ownership before leaving as an owner.
- Home, Products and Shopping List have the same persisted inventory selector.
- Add/edit forms, duplicate checks, purchases and assistant actions retain their
  inventory scope. Editing another member's shared item retains the original author.
- Reminder checks include both personal and current household products, independently
  of the currently selected screen. Notification links retain the item's scope.
- Membership changes require internet. Cached shared items can be edited offline;
  syncing checks membership again and discards that household's cache if access ended.
- Sync runs on screen resume and periodically, rather than via Realtime subscriptions.

## Verification

Build and unit tests:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

Database isolation tests use an in-memory Room database and do not touch Supabase:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.freshtrack.ocr.InventoryDatabaseTest'
```

After deployment, use two test accounts in the same household and a third outsider:

1. Create a household as A. A appears once as owner; personal products stay personal.
2. Join as B with the code. Invalid/old codes fail; B cannot choose an owner role.
3. Add/edit/delete shared products and shopping items from both accounts; sync both
   phones. Confirm personal lists remain private and author IDs stay unchanged.
4. Purchase a shared shopping item and transfer it to the shared inventory. Repeating
   the action on that phone must not transfer it again.
5. As the outsider, confirm direct reads/writes to that household return no records
   or a permission error. Direct membership INSERT/UPDATE/DELETE must fail.
6. Rotate the code; existing members stay, while the old code cannot join anyone.
7. Remove B or leave as B, refresh both phones, and confirm B loses all household
   access but keeps personal items. Reconnect a previously offline B and repeat.
8. Transfer ownership A → B. Old-owner controls disappear; A can then leave.
9. Delete a test household only after confirming its shared inventory can be removed.
   Other households and all personal inventories must remain unchanged.
10. Test reminders for a shared item while Personal is selected, including opening
    its details from a notification.

Concurrent changes to the same row currently use the existing timestamp-based
last-write-wins sync. Independent edits to different items merge; simultaneous
offline quantity edits and purchases on two phones require particular attention
in testing. The current app does not provide a conflict resolution screen.
