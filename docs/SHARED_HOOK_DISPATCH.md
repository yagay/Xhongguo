# Shared read-only native observers

Native bind and render callbacks use one physical hook per Method and independent capture/post-success subscribers. Native exceptions propagate without replay; each observer is fault isolated. Native mutation routes remain separately ordered. The audited reference path and renderer surface transaction are preserved. Registration evidence is not effect evidence.
