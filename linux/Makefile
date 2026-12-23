# make install [PREFIX=/usr] [DESTDIR=...]   make test   make deb
PREFIX ?= /usr/local
ID = io.github.ravarage.VibePlayer
VERSION = $(shell sed -n 's/^VERSION = "\(.*\)"/\1/p' vibeplayer/__init__.py)
SHARE = $(DESTDIR)$(PREFIX)/share

install:
	install -d $(DESTDIR)$(PREFIX)/bin $(SHARE)/vibeplayer/vibeplayer
	install -m644 vibeplayer/*.py $(SHARE)/vibeplayer/vibeplayer/
	cp -R vibeplayer/icons $(SHARE)/vibeplayer/vibeplayer/
	install -d $(SHARE)/vibeplayer/vibeplayer/shaders
	install -m644 ../app/src/main/assets/shaders/* $(SHARE)/vibeplayer/vibeplayer/shaders/
	printf '#!/bin/sh\nPYTHONPATH=%s/share/vibeplayer exec python3 -m vibeplayer "$$@"\n' '$(PREFIX)' > $(DESTDIR)$(PREFIX)/bin/vibeplayer
	chmod 755 $(DESTDIR)$(PREFIX)/bin/vibeplayer
	install -Dm644 data/$(ID).desktop $(SHARE)/applications/$(ID).desktop
	install -Dm644 data/$(ID).metainfo.xml $(SHARE)/metainfo/$(ID).metainfo.xml
	install -Dm644 data/$(ID).svg $(SHARE)/icons/hicolor/scalable/apps/$(ID).svg

test:
	python3 tests/test_logic.py

# Plain ar and tar, so it also builds on systems without dpkg.
deb:
	rm -rf build && mkdir -p build/root build/control
	$(MAKE) install PREFIX=/usr DESTDIR=build/root
	install -Dm644 packaging/copyright build/root/usr/share/doc/vibeplayer/copyright
	sed 's/@VERSION@/$(VERSION)/' packaging/control > build/control/control
	tar --owner=0 --group=0 -C build/root -cJf build/data.tar.xz ./usr
	tar --owner=0 --group=0 -C build/control -cJf build/control.tar.xz ./control
	printf '2.0\n' > build/debian-binary
	mkdir -p dist && rm -f dist/vibeplayer_$(VERSION)_all.deb
	cd build && ar rc ../dist/vibeplayer_$(VERSION)_all.deb debian-binary control.tar.xz data.tar.xz

.PHONY: install test deb
