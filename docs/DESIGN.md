# Design language

Origami, Enhanced Glance and Enhanced Feed share one design language. The canonical document is
**[DESIGN.md in origami-core](https://github.com/dawnofwar911/origami-core/blob/main/DESIGN.md)**
(shared repo, `main`). It is not copied here, so there is only one version.

Read it before any UI work: settings pages, dialogs, sheets, Glance cards, dock, mocks. Match the
existing components (for example, no check ticks on buttons unless the component already draws one:
see section 4.3 there). If your change needs a new component or rule, update DESIGN.md in an
origami-core PR and link it from the Origami PR.

First written 2 Jan 2027 against Origami main b5f3320.
