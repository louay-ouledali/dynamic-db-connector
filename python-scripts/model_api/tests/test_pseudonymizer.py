"""Unit tests for pseudonymizer.py. Run from python-scripts/model_api:  python -m pytest tests -q"""
import os
import re
import sys
from datetime import date

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from pseudonymizer import IT_DETECTORS, FieldPolicy, Pseudonymizer, TOKEN_RE, decade_band  # noqa: E402

NOTE = (
    "Patient PAT-0042 (J.D.), site City Hospital, seen by Dr Martin Leroy on 2026-10-03. "
    "AE onset 05/10/2026, resolved 12OCT2026. Contact: jean.dupont@example.org, 06 12 34 56 78, "
    "+44 20 7946 0958. NIR 1 85 05 76 451 123 45. Kit no. K-20931, arm B. "
    "USUBJID ABC01-003-0042. Mme Claire Dubois called on 3 octobre 2026. Server 10.12.4.87."
)
SENSITIVE = ["PAT-0042", "J.D.", "City Hospital", "Martin Leroy", "2026-10-03", "05/10/2026", "12OCT2026",
             "jean.dupont@example.org", "06 12 34 56 78", "+44 20 7946 0958", "1 85 05 76 451 123 45",
             "K-20931", "arm B", "ABC01-003-0042", "Claire Dubois", "3 octobre 2026", "10.12.4.87"]


def make(**kw):
    return Pseudonymizer(known={"SITE": ["City Hospital"]}, date_shift_days=kw.pop("shift", 100), **kw)


def test_no_identifier_reaches_the_model():
    sent = make().pseudonymise(NOTE)
    for value in SENSITIVE:
        assert value not in sent, value


def test_round_trip_restores_every_value():
    p = make()
    assert p.restore(p.pseudonymise(NOTE)) == NOTE


def test_same_value_gets_the_same_token():
    p = make()
    sent = p.pseudonymise("PAT-0042 then pat-0042 then PAT-0043")
    tokens = TOKEN_RE.findall(sent)
    assert tokens[0] == tokens[1] != tokens[2]


def test_dates_keep_order_and_intervals():
    p = make(shift=-137)
    sent = p.pseudonymise("start 2026-10-06 end 2026-09-29")
    start, end = [date.fromisoformat(d) for d in re.findall(r"\d{4}-\d{2}-\d{2}", sent)]
    assert (end - start).days == -7          # the end-before-start error is still visible
    assert start != date(2026, 10, 6)


def test_date_formats_are_kept():
    p = make(shift=30)
    sent = p.pseudonymise("2026-10-03 | 03/10/2026 | 03OCT2026 | 3 octobre 2026 | 3 October 2026")
    assert sent == "2026-11-02 | 02/11/2026 | 02NOV2026 | 2 novembre 2026 | 2 November 2026"


def test_dates_rewritten_by_the_model_are_moved_back():
    p = make(shift=52)
    p.pseudonymise("start 2026-10-06")                     # the model saw 2026-11-27
    assert p.restore("will start on November 27, 2026") == "will start on October 6, 2026"
    assert p.restore("Nov 27 2026, 27 nov. 2026, 27th November 2026") == "Oct 6 2026, 6 oct. 2026, 6 October 2026"
    assert p.restore("le 27 novembre 2026, 1er décembre 2026") == "le 6 octobre 2026, 10 octobre 2026"


def test_invalid_dates_are_left_alone():
    p = make()
    assert p.pseudonymise("2026-13-45") == "2026-13-45"


def test_dates_the_model_computes_are_moved_back():
    p = make(shift=100)
    p.pseudonymise("visit on 2026-10-03")
    # the model reasons on the shifted timeline: +7 days after the shifted visit
    assert p.restore("follow-up due 2027-01-18") == "follow-up due 2026-10-10"


def test_tokens_rewritten_by_the_model_are_restored():
    p = make()
    p.pseudonymise("PAT-0042 at City Hospital")
    assert p.restore("SUBJ_1, subj-001, SUBJ 001 and SITE_01") == "PAT-0042, PAT-0042, PAT-0042 and City Hospital"
    # a variant that maps to nothing is left as it is, and reported
    assert p.restore("SUBJ_7") == "SUBJ_7"
    assert p.leftovers(p.restore("query for SUBJ_001 and (SUBJ_00")) == ["SUBJ_00"]


def test_tokens_are_not_pseudonymised_twice():
    p = make()
    once = p.pseudonymise("Dr Martin and PAT-0042")
    assert p.pseudonymise(once) == once


def test_blinding_fields_are_dropped_and_ids_tokenised():
    p = make(shift=10)
    row = {"patient_id": "PAT-0001", "site_id": 2, "sex": "F", "birth_year": 1963, "arm": "A",
           "enrollment_date": "2026-08-13", "comment": "seen by Dr Martin"}
    policy = FieldPolicy(identifiers={"patient_id": "SUBJECT"}, dates={"enrollment_date"}, drop={"arm"},
                         generalise={"birth_year": decade_band}, text={"comment"})
    out = p.pseudonymise_record(row, policy)
    assert "arm" not in out
    assert out["patient_id"] == "SUBJ_001"
    assert out["birth_year"] == "1960s"
    assert out["enrollment_date"] == "2026-08-23"
    assert "Martin" not in out["comment"]
    # the same subject written in free text gets the same token
    assert p.pseudonymise("about PAT-0001") == "about SUBJ_001"


def test_keep_list_minimises_columns():
    p = make()
    policy = FieldPolicy(identifiers={"patient_id": "SUBJECT"}, keep={"term"})
    out = p.pseudonymise_record({"patient_id": "PAT-0001", "term": "Nausea", "site_id": 3}, policy)
    assert out == {"patient_id": "SUBJ_001", "term": "Nausea"}


def test_streamed_answer_is_restored_like_the_whole():
    p = make()
    p.pseudonymise(NOTE)
    answer = ("Query for SUBJ_001: the AE resolved on 22JAN2027 before onset 13/01/2027. "
              "Please ask PERSON_001 to confirm by 11 janvier 2027, and copy EMAIL_001.")
    for size in (1, 3, 7, 50):
        r = p.stream_restorer()
        chunks = [answer[i:i + size] for i in range(0, len(answer), size)]
        streamed = "".join(r.feed(c) for c in chunks) + r.flush()
        assert streamed == p.restore(answer), size


def test_report_has_counts_but_no_values():
    p = make()
    p.pseudonymise(NOTE)
    rep = p.report()
    assert rep["replaced"]["SUBJECT"] >= 2 and rep["replaced"]["DATE"] == 4
    text = str(rep)
    for value in SENSITIVE:
        assert value not in text


def test_year_of_birth_in_text_becomes_a_decade():
    p = make()
    assert p.pseudonymise("female, born 1963, née en 1985") == "female, born 1960s, née en 1980s"
    assert p.pseudonymise("born 1960s") == "born 1960s"


def test_ordinary_clinical_text_is_untouched():
    p = make()
    text = "Nausea, MILD, Gastrointestinal disorders, ALT 45 U/L, dose 200 mg twice daily"
    assert p.pseudonymise(text) == text


# IT profile (server logs, configuration and audit data)

IT_NOTE = (
    "Client Acme, mission Mission 1. Target web-server-01.corp.local (192.168.1.10, fe80::1ff:fe23:4567:890a, "
    "MAC 00:1A:2B:3C:4D:5E) failed 2.3.1: owner S-1-5-21-3623811015-3361044348-30300820-1013 can write "
    r"C:\Users\jdoe\AppData and /home/alice/.ssh; contact it-admin@example.org."
)
IT_SENSITIVE = ["Acme", "Mission 1", "web-server-01.corp.local", "192.168.1.10", "fe80::1ff:fe23:4567:890a",
                "00:1A:2B:3C:4D:5E", "S-1-5-21-3623811015-3361044348-30300820-1013", "jdoe", "alice", "it-admin@example.org"]
IT_TECHNICAL = ("NIST-800-53 and CVE-2021-44228 on ARM64; S-1-5-32-544 is Administrators; ::1 is loopback; "
                r"[Convert]::FromBase64String($x); C:\Users\Public; /home/*; arr[::2]; due 2026-10-03; ISO 27001")


def make_it():
    return Pseudonymizer(known={"CLIENT": ["Acme"], "MISSION": ["Mission 1"]}, detectors=IT_DETECTORS, shift_dates=False)


def test_it_profile_removes_client_data():
    sent = make_it().pseudonymise(IT_NOTE)
    for value in IT_SENSITIVE:
        assert not re.search(r"(?<![\w-])%s(?![\w-])" % re.escape(value), sent), value


def test_it_profile_round_trip():
    p = make_it()
    assert p.restore(p.pseudonymise(IT_NOTE)) == IT_NOTE


def test_it_profile_leaves_technical_text_alone():
    assert make_it().pseudonymise(IT_TECHNICAL) == IT_TECHNICAL


def test_never_list_protects_rule_numbers_shaped_like_ips():
    p = Pseudonymizer(detectors=IT_DETECTORS, shift_dates=False, never={"1.3.1.1", "5.2.4.1"})
    sent = p.pseudonymise("Rules 1.3.1.1 and 5.2.4.1 failed on 10.12.4.87")
    assert sent == "Rules 1.3.1.1 and 5.2.4.1 failed on IP_001"


def test_clinical_arm_needs_a_separator():
    p = make()
    assert p.pseudonymise("ARM64 build") == "ARM64 build"
    assert "B" not in p.pseudonymise("arm B, arm: B").replace("ARM_", "")


def test_json_safe_restore():
    import json
    name = 'Acme "R&D" ' + chr(92) + " Lab"            # a quote and a backslash, both special in JSON
    p = Pseudonymizer(known={"CLIENT": [name]}, detectors=IT_DETECTORS, shift_dates=False)
    sent = p.pseudonymise("Summarise for " + name)
    assert sent == "Summarise for CLIENT_001"
    parsed = json.loads(p.restore('{"summary": "CLIENT_001 is at risk"}', json_safe=True))
    assert parsed["summary"] == name + " is at risk"
