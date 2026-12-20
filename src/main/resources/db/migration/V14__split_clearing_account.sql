-- Every cash-in and cash-out locked the one clearing account, so they ran one at a time. Now each uses one of
-- eight. The first one, from version 1, stays in use and keeps its entries and its balance.
INSERT INTO accounts (id, type)
VALUES ('00000000-0000-0000-0000-000000000002', 'SYSTEM'),
       ('00000000-0000-0000-0000-000000000003', 'SYSTEM'),
       ('00000000-0000-0000-0000-000000000004', 'SYSTEM'),
       ('00000000-0000-0000-0000-000000000005', 'SYSTEM'),
       ('00000000-0000-0000-0000-000000000006', 'SYSTEM'),
       ('00000000-0000-0000-0000-000000000007', 'SYSTEM'),
       ('00000000-0000-0000-0000-000000000008', 'SYSTEM');
