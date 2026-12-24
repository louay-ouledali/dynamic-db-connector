"""Pseudonymise text before it reaches a language model, then restore the answer.

The model sees stable tokens (SUBJ_001, PERSON_002, EMAIL_001...) instead of
identifiers, and dates moved by a secret offset, so the order of events and the
intervals between them survive but the real dates do not. The correspondence
table stays in memory on this side and is never sent. The model's answer is
mapped back, so the user reads real values.

Detection is rule-based: it catches the identifier formats configured below and
the values registered as known (site names, investigators...). It does not
guess every possible name in free text, so pair it with data minimisation:
send only the fields a task needs.

One pass per piece of content: tables go through pseudonymise_records(), free
text through pseudonymise(). Text that already came out of either must not be
pseudonymised again, or its dates would move a second time.

Two detector profiles: CLINICAL_DETECTORS (the default: subject numbers, NIR,
kit numbers, treatment arm, initials...) and IT_DETECTORS (MAC and IPv6
addresses, Windows domain SIDs, user names in home paths, internal host names),
for tools that send configuration or audit data. Dates are pseudonymised by
shifting; turn it off with shift_dates=False where dates are not personal data.

No dependencies: drop this file next to any Python LLM connector.

    p = Pseudonymizer(known={"SITE": ["City Hospital"]})
    sent = p.pseudonymise(prompt)          # what the model sees
    answer = p.restore(model(sent))        # what the user sees
    p.report()                             # counts per category, no values
"""

from __future__ import annotations

import hashlib
import json
import re
import secrets
from dataclasses import dataclass, field
from datetime import date, timedelta
from typing import Callable, Iterable

# Token prefixes the restore step recognises
_PREFIXES = {
    "SUBJECT": "SUBJ",
    "PERSON": "PERSON",
    "INITIALS": "INIT",
    "EMAIL": "EMAIL",
    "PHONE": "PHONE",
    "NIR": "NIR",
    "IP": "IP",
    "KIT": "KIT",
    "ARM": "ARM",
    "SITE": "SITE",
    "CLIENT": "CLIENT",
    "MISSION": "MISSION",
    "HOST": "HOST",
    "USER": "USER",
    "MAC": "MAC",
    "SID": "SID",
}
TOKEN_RE = re.compile(r"\b(?:%s)_\d{3,}\b" % "|".join(sorted(set(_PREFIXES.values()))))
# Models sometimes rewrite a token (SITE_11, subj-1, SUBJ 001): restore accepts these variants
LOOSE_TOKEN_RE = re.compile(r"\b(%s)[_ -]?(\d{1,4})\b" % "|".join(sorted(set(_PREFIXES.values()))), re.IGNORECASE)
# What still looks like a token after restore: an answer cut mid-token, or a number the model invented
LEFTOVER_RE = re.compile(r"\b(?:%s)[_-]\d+\b" % "|".join(sorted(set(_PREFIXES.values()))), re.IGNORECASE)

# A capitalised word not glued to "_" or digits, so tokens such as SUBJ_001 are never taken for names
_NAME = r"[A-ZÀ-Ý][A-Za-zÀ-ÿ'’-]+(?!\w)"
_TITLES = r"(?:Dr|Docteur|Pr|Prof|Professeur|Mme|Mlle|Mr|Mrs|Ms|Monsieur|Madame)\.?|M\."

# (category, pattern, group holding the value to replace; 0 = whole match)
_EMAIL = ("EMAIL", re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"), 0)
_PHONE_FR = ("PHONE", re.compile(r"(?<![\w+])(?:\+33[ .]?|0033[ .]?|0)[1-9](?:[ .-]?\d{2}){4}(?!\d)"), 0)
_PHONE_INTL = ("PHONE", re.compile(r"(?<![\w+])\+(?!33)\d{1,3}(?:[ .-]?\d{2,4}){2,5}(?!\d)"), 0)
# A trailing full stop is allowed (end of sentence), a fifth number group is not
_IPV4 = ("IP", re.compile(r"(?<!\d)(?<!\d\.)(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?!\d|\.\d)"), 0)
# A title followed by one or two capitalised words: Dr Martin, Mme Claire Dupont, M. LEROY
_PERSON = ("PERSON", re.compile(r"\b(?:%s)\s+(%s(?:[ -]%s)?)" % (_TITLES, _NAME, _NAME)), 1)

# Detector order matters: the most specific formats run first, and every value
# already replaced by a token is left alone by the later detectors.
CLINICAL_DETECTORS: list[tuple[str, re.Pattern[str], int]] = [
    _EMAIL,
    # French social security number (NIR), 13 digits plus an optional 2-digit key
    ("NIR", re.compile(r"(?<!\d)[12][ .]?\d{2}[ .]?(?:0[1-9]|1[0-2]|[2-9]\d)[ .]?(?:\d{2}|2[AB])"
                       r"[ .]?\d{3}[ .]?\d{3}(?:[ .]?\d{2})?(?!\d)"), 0),
    _PHONE_FR,
    _PHONE_INTL,
    _IPV4,
    # Subject numbers: PAT-0042, SUBJ_17, PT0042, and CDISC-style USUBJID such as ABC01-003-0042
    ("SUBJECT", re.compile(r"\b(?:PATIENT|PAT|SUBJECT|SUBJ|PT)[-_]?\d{2,}(?:[-_]\d+)*\b", re.IGNORECASE), 0),
    ("SUBJECT", re.compile(r"\b[A-Z][A-Z0-9]{2,}(?:-\d{2,5}){2,3}\b"), 0),
    # Blinding: kit and randomisation numbers, treatment arm written in free text
    ("KIT", re.compile(r"(?i:\b(?:kit|bo[iî]te|box|randomi[sz]ation(?:\s+(?:number|num[ée]ro))?|rando)"
                       r"\s*(?:n[°o]\.?|no\.?|#|:)?\s*)(?!\d{4}-\d{2}-\d{2}\b|\d{2}/\d{2}/\d{4})([A-Z0-9][A-Z0-9-]{2,})\b"), 1),
    # A separator is required, so "arm B" is caught but "ARM64" is not
    ("ARM", re.compile(r"(?i:\b(?:arm|bras|treatment group|groupe de traitement)(?:\s+|\s*:\s*))([A-Z0-9]{1,3})\b"), 1),
    _PERSON,
    # Initials: J.D., J. D. M., or "initiales : JD"
    ("INITIALS", re.compile(r"(?<![A-Za-z])[A-Z]\.\s?[A-Z]\.(?:\s?[A-Z]\.)?"), 0),
    ("INITIALS", re.compile(r"(?i:\binitiale?s?\s*:?\s*)([A-Z]{2,3})\b"), 1),
]
DEFAULT_DETECTORS = CLINICAL_DETECTORS

# Configuration and audit data: no clinical patterns (NIST-800-53 or CVE-2021-44228 are not subject numbers)
IT_DETECTORS: list[tuple[str, re.Pattern[str], int]] = [
    _EMAIL,
    ("MAC", re.compile(r"(?<![\w:-])(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}(?![\w:-])"), 0),
    # IPv6, full or compressed with at least one group before "::" (so "::1" and code such as "[::2]" are left alone)
    ("IP", re.compile(r"(?<![\w:])(?:[0-9A-Fa-f]{1,4}:){7}[0-9A-Fa-f]{1,4}(?![\w:])"), 0),
    ("IP", re.compile(r"(?<![\w:])[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*::(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*)?(?![\w:])"), 0),
    _IPV4,
    # Domain and machine SIDs identify an organisation; well-known SIDs (S-1-5-32-544...) are left alone
    ("SID", re.compile(r"\bS-1-5-21(?:-\d+){3,4}\b"), 0),
    # User names inside home paths: C:\Users\jdoe, /home/jdoe
    ("USER", re.compile(r"(?i:\b[A-Z]:\\+Users\\+)(?!(?:Public|Default|All Users)\b)([A-Za-z0-9][^\\/\s\"'<>*?|:%$]*)"), 1),
    ("USER", re.compile(r"(?<![\w/])/home/([A-Za-z0-9][A-Za-z0-9._-]*)"), 1),
    # Internal host names: web-01.corp.local, host.docker.internal
    ("HOST", re.compile(r"\b(?:[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?\.)+(?:local|lan|corp|internal|intra|localdomain)\b",
                        re.IGNORECASE), 0),
    _PHONE_FR,
    _PHONE_INTL,
    _PERSON,
]

# A year of birth written in free text is reduced to its decade (not restored: the model never needs it)
BIRTH_YEAR_RE = re.compile(r"(?i:\b(?:born(?: in)?|n[ée]e? en|year of birth|birth year|ann[ée]e de naissance)\s*:?\s*)"
                           r"((?:19|20)\d{2})\b")

_MONTHS_SAS = ["JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"]
# Month names in words, per style; a date keeps the style it was written in
_MONTH_STYLES = [
    ["january", "february", "march", "april", "may", "june", "july",
     "august", "september", "october", "november", "december"],
    ["janvier", "février", "mars", "avril", "mai", "juin", "juillet",
     "août", "septembre", "octobre", "novembre", "décembre"],
    ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"],
    ["janv", "févr", "mars", "avr", "mai", "juin", "juil", "août", "sept", "oct", "nov", "déc"],
]
_MONTH_WORDS = sorted({m for style in _MONTH_STYLES for m in style}, key=len, reverse=True)
_WORDS = "|".join(_MONTH_WORDS)

DATE_RE = re.compile(
    r"(?P<iso>(?<!\d)(?P<iy>\d{4})-(?P<im>\d{2})-(?P<id>\d{2})(?!\d))"
    r"|(?P<fr>(?<![\d/])(?P<fd>\d{2})/(?P<fm>\d{2})/(?P<fy>\d{4})(?![\d/]))"
    r"|(?P<sas>(?<![A-Za-z0-9])(?P<sd>\d{2})(?P<smon>%s)(?P<sy>\d{4})(?![A-Za-z0-9]))"
    # 3 octobre 2026, 1er mars 2026, 27 Nov. 2025
    r"|(?P<txt>(?<!\d)(?P<td>\d{1,2})(?:er|st|nd|rd|th)?\s+(?P<tmon>%s)(?P<tdot>\.?)\s+(?P<ty>\d{4})(?!\d))"
    # November 27, 2025 and Nov 27 2025 (models often answer in this form)
    r"|(?P<us>(?<![A-Za-zÀ-ÿ])(?P<umon>%s)(?P<udot>\.?)\s+(?P<ud>\d{1,2})(?:st|nd|rd|th)?(?P<ucomma>,?)\s+(?P<uy>\d{4})(?!\d))"
    % ("|".join(_MONTHS_SAS), _WORDS, _WORDS),
    re.IGNORECASE,
)


def _month_word(word: str, new_month: int) -> tuple[int, str]:
    """Month number of `word`, and the word for `new_month` in the same language, length and case."""
    low = word.lower()
    style = next(s for s in _MONTH_STYLES if low in s)
    out = style[new_month - 1] if new_month else ""
    if word.isupper():
        out = out.upper()
    elif word[0].isupper():
        out = out.capitalize()
    return style.index(low) + 1, out


def _shift_date(m: re.Match[str], days: int) -> str:
    """Move one matched date by `days`, keeping its format. Invalid dates are left as they are."""
    try:
        if m.group("iso"):
            d = date(int(m.group("iy")), int(m.group("im")), int(m.group("id"))) + timedelta(days=days)
            return d.isoformat()
        if m.group("fr"):
            d = date(int(m.group("fy")), int(m.group("fm")), int(m.group("fd"))) + timedelta(days=days)
            return d.strftime("%d/%m/%Y")
        if m.group("sas"):
            mon = m.group("smon")
            d = date(int(m.group("sy")), _MONTHS_SAS.index(mon.upper()) + 1, int(m.group("sd"))) + timedelta(days=days)
            out_mon = _MONTHS_SAS[d.month - 1]
            return f"{d.day:02d}{out_mon if mon.isupper() else out_mon.capitalize()}{d.year}"
        if m.group("txt"):
            month, _ = _month_word(m.group("tmon"), 0)
            d = date(int(m.group("ty")), month, int(m.group("td"))) + timedelta(days=days)
            return f"{d.day} {_month_word(m.group('tmon'), d.month)[1]}{m.group('tdot')} {d.year}"
        month, _ = _month_word(m.group("umon"), 0)
        d = date(int(m.group("uy")), month, int(m.group("ud"))) + timedelta(days=days)
        return f"{_month_word(m.group('umon'), d.month)[1]}{m.group('udot')} {d.day}{m.group('ucomma')} {d.year}"
    except (ValueError, StopIteration):
        return m.group(0)


def decade_band(year) -> str:
    """Generalise a year of birth to its decade, e.g. 1963 -> '1960s'."""
    try:
        return f"{int(year) // 10 * 10}s"
    except (TypeError, ValueError):
        return ""


@dataclass
class FieldPolicy:
    """How to treat each column of a structured record before it goes into a prompt."""
    identifiers: dict[str, str] = field(default_factory=dict)        # column -> category, e.g. {"patient_id": "SUBJECT"}
    dates: set[str] = field(default_factory=set)                       # columns shifted like dates in text
    drop: set[str] = field(default_factory=set)                        # never sent, e.g. {"arm"} to keep the blind
    generalise: dict[str, Callable] = field(default_factory=dict)      # column -> function, e.g. {"birth_year": decade_band}
    text: set[str] = field(default_factory=set)                        # free-text columns run through pseudonymise()
    keep: set[str] | None = None                                       # if set, every column not listed anywhere is dropped


class Pseudonymizer:
    """One instance per conversation: tokens stay consistent inside it, and the
    correspondence table dies with it."""

    def __init__(self, known: dict[str, Iterable[str]] | None = None,
                 detectors: list[tuple[str, re.Pattern[str], int]] | None = None,
                 date_shift_days: int | None = None, shift_dates: bool = True,
                 never: Iterable[str] | None = None):
        self._detectors = detectors if detectors is not None else DEFAULT_DETECTORS
        self._known = self._compile_known(known or {})
        # Values a detector may match but that are not personal data, e.g. rule numbers shaped like an IP (1.3.1.1)
        self._never = {str(v).strip() for v in never or () if str(v).strip()}
        self._to_token: dict[tuple[str, str], str] = {}
        self._to_value: dict[str, str] = {}
        self._counters: dict[str, int] = {}
        self._counts: dict[str, int] = {}
        self._shift_dates = shift_dates
        # Secret, non-zero offset between 60 and 400 days in either direction
        self._shift = date_shift_days if date_shift_days is not None else \
            secrets.choice([-1, 1]) * (60 + secrets.randbelow(341))

    @staticmethod
    def _compile_known(known: dict[str, Iterable[str]]) -> list[tuple[str, re.Pattern[str]]]:
        out = []
        for category, values in known.items():
            # Longest first so "City Hospital North" wins over "City Hospital"
            for v in sorted({str(v).strip() for v in values if str(v).strip()}, key=len, reverse=True):
                out.append((category, re.compile(r"(?<!\w)%s(?!\w)" % re.escape(v), re.IGNORECASE)))
        return out

    def _token(self, category: str, value: str) -> str:
        key = (category, value.strip().upper())
        if key not in self._to_token:
            n = self._counters.get(category, 0) + 1
            self._counters[category] = n
            token = f"{_PREFIXES.get(category, category)}_{n:03d}"
            self._to_token[key] = token
            self._to_value[token] = value
        self._counts[category] = self._counts.get(category, 0) + 1
        return self._to_token[key]

    def _replace(self, text: str, category: str, pattern: re.Pattern[str], group: int) -> str:
        def sub(m: re.Match[str]) -> str:
            value = m.group(group)
            if not value or TOKEN_RE.fullmatch(value) or value in self._never:
                return m.group(0)
            start, end = m.start(group) - m.start(), m.end(group) - m.start()
            whole = m.group(0)
            return whole[:start] + self._token(category, value) + whole[end:]
        return pattern.sub(sub, text)

    def pseudonymise(self, text: str) -> str:
        """Return the text the model may see."""
        if not text:
            return text
        for category, pattern in self._known:
            text = self._replace(text, category, pattern, 0)
        for category, pattern, group in self._detectors:
            text = self._replace(text, category, pattern, group)

        def generalise(m: re.Match[str]) -> str:
            self._counts["BIRTH_YEAR"] = self._counts.get("BIRTH_YEAR", 0) + 1
            return m.group(0)[:m.start(1) - m.start()] + decade_band(m.group(1))
        text = BIRTH_YEAR_RE.sub(generalise, text)
        if self._shift_dates:
            def shift(m: re.Match[str]) -> str:
                out = _shift_date(m, self._shift)
                if out != m.group(0):
                    self._counts["DATE"] = self._counts.get("DATE", 0) + 1
                return out
            text = DATE_RE.sub(shift, text)
        return text

    def pseudonymise_record(self, record: dict, policy: FieldPolicy) -> dict:
        """Apply a column policy to one row (a dict). Returns a new dict."""
        out = {}
        listed = set(policy.identifiers) | policy.dates | set(policy.generalise) | policy.text
        for col, value in record.items():
            if col in policy.drop:
                self._counts["DROPPED_FIELD"] = self._counts.get("DROPPED_FIELD", 0) + 1
                continue
            if policy.keep is not None and col not in policy.keep and col not in listed:
                continue
            if value is None:
                out[col] = None
            elif col in policy.identifiers:
                out[col] = self._token(policy.identifiers[col], str(value))
            elif col in policy.dates:
                out[col] = self.pseudonymise(str(value)) if self._shift_dates else str(value)
            elif col in policy.generalise:
                out[col] = policy.generalise[col](value)
            elif col in policy.text:
                out[col] = self.pseudonymise(str(value))
            else:
                out[col] = value
        return out

    def pseudonymise_records(self, rows: Iterable[dict], policy: FieldPolicy) -> list[dict]:
        return [self.pseudonymise_record(r, policy) for r in rows]

    def restore(self, text: str, json_safe: bool = False) -> str:
        """Map tokens back to real values and move dates back to the real timeline.
        json_safe escapes restored values, for an answer that will be parsed as JSON."""
        if not text:
            return text

        def value(m: re.Match[str]) -> str:
            v = self._to_value.get(f"{m.group(1).upper()}_{int(m.group(2)):03d}")
            if v is None:
                return m.group(0)
            return json.dumps(v, ensure_ascii=False)[1:-1] if json_safe else v
        text = LOOSE_TOKEN_RE.sub(value, text)
        if self._shift_dates:
            # Every date the model saw was shifted, so any date it writes lives on the shifted timeline
            text = DATE_RE.sub(lambda m: _shift_date(m, -self._shift), text)
        return text

    @staticmethod
    def leftovers(restored_text: str) -> list[str]:
        """Token-like strings still present after restore, to warn the user instead of failing silently."""
        return LEFTOVER_RE.findall(restored_text)

    def restorable_spans(self, text: str) -> list[tuple[int, int]]:
        spans = [m.span() for m in LOOSE_TOKEN_RE.finditer(text)]
        if self._shift_dates:
            spans += [m.span() for m in DATE_RE.finditer(text)]
        return spans

    def stream_restorer(self) -> "StreamRestorer":
        return StreamRestorer(self)

    def report(self) -> dict:
        """What was replaced, by category. Never contains the values themselves."""
        return {"replaced": dict(sorted(self._counts.items())),
                "distinct_values": dict(sorted(self._counters.items())),
                "dates_shifted": self._shift_dates}

    @staticmethod
    def fingerprint(text: str) -> str:
        """SHA-256 of what was sent, for the audit trail."""
        return hashlib.sha256(text.encode("utf-8")).hexdigest()


class StreamRestorer:
    """Restore a streamed answer chunk by chunk. A token or a date can arrive split
    across chunks, so the last few dozen characters are held back until the text
    after them is known."""

    HOLD = 40

    def __init__(self, p: Pseudonymizer):
        self._p = p
        self._raw = ""
        self._cut = 0
        self._emitted = 0

    def feed(self, chunk: str) -> str:
        self._raw += chunk
        return self._emit_until(self._safe_cut(len(self._raw) - self.HOLD))

    def flush(self) -> str:
        return self._emit_until(len(self._raw))

    def _safe_cut(self, limit: int) -> int:
        if limit <= self._cut:
            return self._cut
        i = max(self._raw.rfind(c, 0, limit + 1) for c in (" ", "\n", "\t"))
        for start, end in self._p.restorable_spans(self._raw):
            if start < i < end:
                i = start
        return i if i > self._cut else self._cut

    def _emit_until(self, cut: int) -> str:
        if cut <= self._cut:
            return ""
        restored = self._p.restore(self._raw[:cut])
        out = restored[self._emitted:]
        self._emitted, self._cut = len(restored), cut
        return out
