# SPDX-License-Identifier: Apache-2.0
"""Display-free fakes shared by the companion window tests."""

import opos_gpu_link as link


def assert_outlined_buttons(case, buttons):
    expected = {
        "fg": link.DIALOG_INK,
        "bg": link.DIALOG_PAPER,
        "activeforeground": link.DIALOG_PAPER,
        "activebackground": link.DIALOG_INK,
        "disabledforeground": link.DIALOG_SECONDARY,
        "relief": "solid",
        "bd": 1,
        "highlightthickness": 1,
        "highlightbackground": link.DIALOG_INK,
        "highlightcolor": link.DIALOG_INK,
    }
    for button in buttons:
        case.assertEqual({key: button.options[key] for key in expected}, expected)


class FakeWindow:
    def __init__(self, parent):
        self.parent = parent
        self.options = {}
        self.after_calls = {}
        self.bindings = {}
        self.protocols = {}
        self.destroyed = False
        self.title_text = None
        self.focused_widget = None
        self.next_after_id = 0

    def title(self, value):
        self.title_text = value

    def transient(self, _parent):
        pass

    def grab_set(self):
        self.parent.grab = self

    def configure(self, **options):
        self.options.update(options)

    def after(self, delay, callback):
        self.next_after_id += 1
        timer_id = f"after-{self.next_after_id}"
        self.after_calls.setdefault(delay, []).append((timer_id, callback))
        return timer_id

    def after_cancel(self, timer_id):
        for callbacks in self.after_calls.values():
            callbacks[:] = [(scheduled, callback) for scheduled, callback in callbacks
                            if scheduled != timer_id]

    def run_after(self, delay):
        _, callback = self.after_calls[delay].pop(0)
        callback()

    def pending_after_count(self):
        return sum(len(callbacks) for callbacks in self.after_calls.values())

    def focus_get(self):
        return self.focused_widget

    def bind(self, event, callback):
        self.bindings[event] = callback

    def protocol(self, name, callback):
        self.protocols[name] = callback

    def destroy(self):
        self.destroyed = True
        if getattr(self.parent, "grab", None) is self:
            self.parent.grab = None


class FakeWidget:
    def __init__(self, parent, **options):
        self.parent = parent
        self.options = options
        self.pack_options = None
        self.focused = False

    def pack(self, **options):
        self.pack_options = options

    def pack_forget(self):
        self.pack_options = None

    def configure(self, **options):
        self.options.update(options)

    def focus_set(self):
        self.focused = True
        self.parent.focused_widget = self

    def invoke(self):
        if self.options.get("state") != "disabled":
            self.options["command"]()


class FakeTk:
    def __init__(self):
        self.labels = []
        self.buttons = []

    def Toplevel(self, parent):  # noqa: N802
        return FakeWindow(parent)

    def Label(self, parent, **options):  # noqa: N802
        label = FakeWidget(parent, **options)
        self.labels.append(label)
        return label

    def Button(self, parent, **options):  # noqa: N802
        button = FakeWidget(parent, **options)
        self.buttons.append(button)
        return button
