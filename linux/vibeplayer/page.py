"""A screen: the app bar with title, actions and search, and a body."""
from gi.repository import Adw, Gtk

from .widgets import CENTER, H, V, box, clear, icon_button, label


class AppBar(Gtk.WindowHandle):
    """Title and actions, or the search field in their place."""

    def __init__(self, page, title, back=None, search=None, hint=""):
        super().__init__(css_classes=["bar"])
        self.title, self.subtitle = label(title, "title-l"), label("", "body-s", "muted", visible=False)
        self.back = icon_button("arrow-back", "Back", back or self.stop_search)
        self._has_back = bool(back)
        self.back.set_visible(self._has_back)
        self.actions = box(H, valign=CENTER)
        self._search = search
        self.field = Gtk.Text(placeholder_text=hint, hexpand=True, css_classes=["search"], valign=CENTER, visible=False, margin_start=8)
        self.clear = icon_button("close", "Clear the search", lambda: (self.field.set_text(""), self.field.grab_focus()), 20, "muted")
        self.clear.set_visible(False)
        self.field.connect("changed", self._typed)
        self.texts = box(V, self.title, self.subtitle, hexpand=True, valign=CENTER, margin_start=0 if back else 12)
        if back:
            self.texts.set_margin_start(4)
        # Only a desktop shows window buttons; phone shells leave them out.
        self.set_child(box(H, self.back, self.texts, self.field, self.clear, self.actions, Gtk.WindowControls(side=Gtk.PackType.END, valign=CENTER)))
        self.searching = False
        page.bar = self

    def add(self, symbol, tip, action):
        b = icon_button(symbol, tip, action, 24, "muted")
        self.actions.append(b)
        return b

    @property
    def query(self):
        """What is searched for now; "" outside a search."""
        return self.field.get_text().strip() if self.searching else ""

    def set_subtitle(self, text):
        self.subtitle.set_label(text)
        self.subtitle.set_visible(bool(text))

    def _typed(self, field):
        self.clear.set_visible(bool(field.get_text()) and self.searching)
        if self._search and self.searching:
            self._search(field.get_text())

    def start_search(self):
        self._show(True)
        self.field.grab_focus()

    def stop_search(self):
        self._show(False)
        self.field.set_text("")
        if self._search:
            self._search(None)

    def _show(self, searching):
        self.searching = searching
        self.field.set_visible(searching)
        self.texts.set_visible(not searching)
        self.actions.set_visible(not searching)
        self.back.set_visible(searching or self._has_back)


class Page(Adw.NavigationPage):
    """An app bar with a body below; `body` can be exchanged."""

    def __init__(self, window, title, hint=""):
        super().__init__(title=title)
        self.window = window
        AppBar(self, title, None if self.is_home else self.go_back, self.search, hint)
        self._body = Gtk.Box(orientation=V, vexpand=True)
        self.set_child(box(V, self.bar, self._body))

    is_home = False

    def go_back(self):
        if self.bar.searching:
            self.bar.stop_search()
        else:
            self.window.nav.pop()

    def search(self, query):
        pass

    @property
    def shown(self):
        return self._body.get_first_child()

    def show(self, widget):
        clear(self._body)
        self._body.append(widget)
