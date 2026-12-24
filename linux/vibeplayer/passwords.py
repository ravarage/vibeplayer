"""Passwords of servers, in the phone's keyring, or only until the app closes when there is none; never in the app's own files."""
import re
from urllib.parse import quote

try:
    import gi
    gi.require_version("Secret", "1")
    from gi.repository import Secret
    _SCHEMA = Secret.Schema.new("io.github.vibeplayer.Jellyfin", Secret.SchemaFlags.NONE,  # the name of the first use; another one would lose what is kept
                                {"server": Secret.SchemaAttributeType.STRING, "user": Secret.SchemaAttributeType.STRING})
except (ImportError, ValueError):
    Secret = None

_known = {}                      # (server, user) -> password, while the app runs
_ADDRESS = re.compile(r"([\w+.-]+://)([^/?#@:]+)(?::([^/?#]*))?@([^/?#@]*)")


def keep(server, user, password):
    """Slow: the keyring may ask to be unlocked."""
    if _known.get((server, user)) == password:
        return
    _known[server, user] = password
    if Secret:
        try:
            Secret.password_store_sync(_SCHEMA, {"server": server, "user": user}, Secret.COLLECTION_DEFAULT, f"Vibe Player: {server}", password, None)
        except Exception as e:  # no keyring runs: asked for again next time
            print("keyring:", e)


def _place(address):
    found = parts(address)
    return found and (found[0] + found[3], found[1])


def forget(address, others=()):
    """The password of [address] was refused, or its link removed: it is asked for again, unless one of [others] is for the same server and user."""
    place = _place(address)
    if place and place not in map(_place, others):
        drop(*place)


def drop(server, user):
    _known.pop((server, user), None)
    if Secret:
        try:
            Secret.password_clear_sync(_SCHEMA, {"server": server, "user": user}, None)
        except Exception as e:
            print("keyring:", e)


def find(server, user):
    """None when there is none. Slow, like `keep`."""
    found = _known.get((server, user))
    if found is None and Secret:
        try:
            found = Secret.password_lookup_sync(_SCHEMA, {"server": server, "user": user}, None)
        except Exception as e:
            print("keyring:", e)
    if found is not None:
        _known[server, user] = found
    return found


# Addresses with a sign-in: "http://me:secret@host/a.mkv"

def parts(address):
    """(scheme with "://", user, password or None, server), or None when there is no user in it."""
    m = _ADDRESS.match(address) if "@" in address else None
    return m and m.groups()


def _with(address, password):
    scheme, user, _, server = parts(address)
    return f"{scheme}{user}{'' if password is None else ':' + password}@{server}{address[_ADDRESS.match(address).end():]}"


def without(address):
    """[address] without its password: what may be written to the disk (SignIns.kt)."""
    return _with(address, None) if parts(address) else address


def lacks(address):
    """There is a user in it but no password."""
    found = parts(address)
    return bool(found) and found[2] is None


def given(address, password):
    """[address] with a [password] as it was typed."""
    return _with(address, quote(password, safe=""))


def filled(address):
    """[address] with the password kept for it, if there is one; a password that is in it is kept. Slow, like `keep`."""
    found = parts(address)
    if not found:
        return address
    scheme, user, password, server = found
    if password is None:
        return _with(address, find(scheme + server, user))
    keep(scheme + server, user, password)
    return address
