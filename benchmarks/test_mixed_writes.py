"""Exercise reconciliation against real V1 tables, including equal-count mismatches."""

import unittest
from unittest.mock import patch
from uuid import uuid4

from benchmark import dataset, parameters
from database import cluster, execute
from mixed_writes import receipts, reconcile


class WriteAuditTest(unittest.TestCase):
    def test_out_of_order_receipts_must_bijectively_cover_the_window(self):
        first = "01900000-0000-7000-8000-000000000001"
        second = "01900000-0000-7000-8000-000000000002"
        a = f"0 {first} " + "a" * 32
        b = f"1 {second} " + "b" * 32
        self.assertEqual(receipts([b, a], 2)[0][0], first)
        for lines in ([a], [a, a], [a, b.replace(second, first)], [a, b.replace("b", "a")],
                      [a, "2" + b[1:]], [a, b.replace(second, str(uuid4()))], [a, b + "'"]):
            with self.subTest(lines=lines), self.assertRaises(ValueError):
                receipts(lines, 2)

    def test_only_access_audit_can_arrive_late(self):
        with cluster() as (_, pg):
            execute(pg, dataset("en", parameters("10k")))
            actor = execute(pg, """
                INSERT INTO freesia.sys_account(username, password_hash)
                VALUES ('fixture-writer','$argon2id$disabled') RETURNING id
            """)
            key = execute(pg, f"""
                INSERT INTO freesia.mail_group(creator_id,creator_name,name,enabled,sort)
                VALUES ('{actor}','fixture-writer','Mixed-Trial/8-0',false,0) RETURNING id
            """)
            trace = uuid4().hex
            lines = [f"0 {key} {trace}"]

            def check():
                return reconcile(pg, 8, lines, 1, 1)

            with self.assertRaisesRegex(RuntimeError, "operation"):
                check()
            execute(pg, f"""
                INSERT INTO freesia.sys_operation_log(actor_id,username,action,target_type,target_id,
                    result,outcome_code,trace_id,correlation_id,occurred_at,user_agent)
                VALUES ('{actor}','fixture-writer','system:mail-group:create','MAIL_GROUP','{key}',
                    1,'OK','{trace}',uuidv7(),now(),'Trial/8')
            """)
            with patch("mixed_writes.time.monotonic", side_effect=[0, 11]), self.assertRaisesRegex(RuntimeError, "access"):
                check()
            insert = f"""
                INSERT INTO freesia.sys_api_log(account_id,username,request_method,request_uri,
                    http_status,business_code,result,trace_id,api_time,user_agent,client_ip,cost_time_ms)
                VALUES ('{actor}','fixture-writer','POST','/api/mail-group/create',
                    200,200,1,'{trace}',now(),'Trial/8','192.0.2.1',1)
            """
            with patch("mixed_writes.time.sleep", side_effect=lambda _: execute(pg, insert)) as wait:
                self.assertEqual(check(), dict(committed=1, audited=1, access_audited=1))
                wait.assert_called_once()
            execute(pg, "UPDATE freesia.sys_api_log SET account_id=NULL WHERE user_agent='Trial/8'")
            with self.assertRaisesRegex(RuntimeError, "access"):
                check()
            execute(pg, "UPDATE freesia.sys_operation_log SET target_id='other' WHERE user_agent='Trial/8'")
            with self.assertRaisesRegex(RuntimeError, "operation"):
                check()
            execute(pg, "UPDATE freesia.mail_group SET enabled=true")
            with self.assertRaisesRegex(RuntimeError, "group"):
                check()
