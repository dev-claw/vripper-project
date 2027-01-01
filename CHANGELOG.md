# Changelog

## [7.8.0](https://github.com/dev-claw/vripper-project/compare/7.7.0...7.8.0) (2027-01-01)


### Features

* **core:** Refactor endpoint failure boundaries ([a56ef5e](https://github.com/dev-claw/vripper-project/commit/a56ef5eb0014fd0292da9d5d19a518bf977f4450))
* **core:** refactor grpc endpoint interface ([b6cfd22](https://github.com/dev-claw/vripper-project/commit/b6cfd221bbd2e9fc5414e8b3bb5785028c0c265f))
* **gui:** redesign interface with shared components and new library workspaces ([4f56537](https://github.com/dev-claw/vripper-project/commit/4f56537cabfaa0775000ddd54448a1afe3aec7e6))
* **protocol:** add independent wire protocol version check ([96bb9f7](https://github.com/dev-claw/vripper-project/commit/96bb9f7a942cfad259a86fceff7b388602dbc0b0))
* **tls:** add signed-certificate TLS and trust management for remote sessions ([b1543e4](https://github.com/dev-claw/vripper-project/commit/b1543e430c717f98a52638c7a0ed0258c3b83d7b))


### Bug Fixes

* **gui:** prevent status pill truncation and clarify reverse-proxy copy ([0aed343](https://github.com/dev-claw/vripper-project/commit/0aed3438006f3f00c87babc75faadeec03e4fd6e))
* **gui:** report server version on startup mismatch ([6098248](https://github.com/dev-claw/vripper-project/commit/60982480414533c82e22bebad633202114877006))

## [7.7.0](https://github.com/dev-claw/vripper-project/compare/7.6.0...7.7.0) (2026-12-27)


### Features

* **gui:** implement connection state management with error handling and recovery notifications ([59026b7](https://github.com/dev-claw/vripper-project/commit/59026b74d4d6b0cc3735d4aadb8a404895737dc6))
* **post:** enhance post model management with improved error handling and selection resolution ([2ea0dd3](https://github.com/dev-claw/vripper-project/commit/2ea0dd3132711dbce299308e135205e57024b587)), closes [#458](https://github.com/dev-claw/vripper-project/issues/458)
* **table:** implement persisted column management for various tables ([0a317e2](https://github.com/dev-claw/vripper-project/commit/0a317e227f111405dce36f2fb70d406843485099)), closes [#454](https://github.com/dev-claw/vripper-project/issues/454)


### Bug Fixes

* **gui:** apply post updates in batches and sort the list once ([#455](https://github.com/dev-claw/vripper-project/issues/455)) ([6a36244](https://github.com/dev-claw/vripper-project/commit/6a362442087753fada7e4d494f3e6e7b6612f71a))
* **gui:** build task cards only for visible rows ([#456](https://github.com/dev-claw/vripper-project/issues/456)) ([5aa1963](https://github.com/dev-claw/vripper-project/commit/5aa19633188e7410e23f4c220cc0af9f5f475618))
* **imx:** use one request per image to get the original filename ([#433](https://github.com/dev-claw/vripper-project/issues/433)) ([81aaec3](https://github.com/dev-claw/vripper-project/commit/81aaec343655c9767d730cc0ab814f2969fe0e66))

## [7.6.0](https://github.com/dev-claw/vripper-project/compare/7.5.0...7.6.0) (2026-12-26)


### Features

* **post:** add revision tracking and refactor queue state management ([2262365](https://github.com/dev-claw/vripper-project/commit/22623659bce86b1577390f6cedd90526f23cbf7b))
* **state:** unify thread, subscription, and task change streams ([463769b](https://github.com/dev-claw/vripper-project/commit/463769b3383ecd29fa817f5855cb492b996c91ec))

## [7.5.0](https://github.com/dev-claw/vripper-project/compare/7.4.0...7.5.0) (2026-12-24)


### Features

* **download:** remove SharedLock and update DownloadService to use coordinator pattern ([945b141](https://github.com/dev-claw/vripper-project/commit/945b141ffef4000edba0060b6557ff8d2d8b80f7))

## [7.4.0](https://github.com/dev-claw/vripper-project/compare/7.3.1...7.4.0) (2026-12-23)


### Features

* **connection:** refactor proxy settings to support multiple proxy types ([7ba289a](https://github.com/dev-claw/vripper-project/commit/7ba289aab88678778e3365b61bf4a6c041afeaea))
* **core:** implement rate limiting logic with exception handling ([c259daa](https://github.com/dev-claw/vripper-project/commit/c259daa644909a297238598080634c4d59e8cdbe))
* **grid:** optimize cell refresh logic and improve preview handling ([c3b4631](https://github.com/dev-claw/vripper-project/commit/c3b4631e25508dc88a9707ea8c3b873d46521974))
* **settings:** add option to use lowercase file extensions for downloaded images ([dfd1cb0](https://github.com/dev-claw/vripper-project/commit/dfd1cb0da860ad8170148cd66fa11107022dcf8a))
* **task:** add related posts support in task entity and repository ([b985dfa](https://github.com/dev-claw/vripper-project/commit/b985dfa0434051e8298465038f828c2237368f52))
* **tasks:** add SharedSecurityToken for managing security tokens in thanks requests ([5892925](https://github.com/dev-claw/vripper-project/commit/5892925f9b76876528c162b1e5eb4717147b5c91))


### Bug Fixes

* **core:** enhance performance ([e82c9f0](https://github.com/dev-claw/vripper-project/commit/e82c9f0dd743f07fb3e74e003ef5574c4298c994))
* **core:** performance issue ([85411a0](https://github.com/dev-claw/vripper-project/commit/85411a0e8455047ea52a9fa9778fe00f6c14f93f))
* **security:** set default admin credentials for Web UI login ([d95b37d](https://github.com/dev-claw/vripper-project/commit/d95b37da4c735b82f7fbb0f4dbfdbe3d0feccfab))

## [7.3.1](https://github.com/dev-claw/vripper-project/compare/7.3.0...7.3.1) (2026-12-19)


### Bug Fixes

* **core:** performance issue ([526a715](https://github.com/dev-claw/vripper-project/commit/526a715bad831f24f1b1c13cd3f4e0953da2b15c))
* **core:** rate limit logic bug ([6ee659e](https://github.com/dev-claw/vripper-project/commit/6ee659e1a04c653f362d1b67643de32d38a466b5))
* **gui:** columns with not saved ([ede6fb9](https://github.com/dev-claw/vripper-project/commit/ede6fb981c283295a00135b291b6229159ac7390)), closes [#418](https://github.com/dev-claw/vripper-project/issues/418)
* **gui:** multi post delete issue ([ad2e888](https://github.com/dev-claw/vripper-project/commit/ad2e8888fe477928e5770a489943b7a94b9c0ce1)), closes [#420](https://github.com/dev-claw/vripper-project/issues/420)
* **gui:** table sorting regression ([2dae026](https://github.com/dev-claw/vripper-project/commit/2dae026e05fa2f39bad84bdf2c8d75f951b56db1)), closes [#419](https://github.com/dev-claw/vripper-project/issues/419)

## [7.3.0](https://github.com/dev-claw/vripper-project/compare/7.2.1...7.3.0) (2026-12-01)


### Features

* **core:** support sock5 proxy ([a7f5d35](https://github.com/dev-claw/vripper-project/commit/a7f5d35136569392e94f9025b7a2d49ab5fa5e53))


### Bug Fixes

* **core:** don't remove zip artifacts when deleting a post ([3a722fb](https://github.com/dev-claw/vripper-project/commit/3a722fbaeecc47cc31b30d6e16d8ffe64fb9698b))
* **gui:** show prefix field ([c48ed68](https://github.com/dev-claw/vripper-project/commit/c48ed6859755b79c8dcab7f14ffdc4a2713f8e99))

## [7.2.1](https://github.com/dev-claw/vripper-project/compare/7.2.0...7.2.1) (2026-11-30)


### Bug Fixes

* **web:** fix broken grpc connection ([fe39eaa](https://github.com/dev-claw/vripper-project/commit/fe39eaa2b741cfa4e0ff8d701e339af8dbcc71b8))

## [7.2.0](https://github.com/dev-claw/vripper-project/compare/7.1.0...7.2.0) (2026-11-30)


### Features

* **core:** configurable log level ([c9eefd0](https://github.com/dev-claw/vripper-project/commit/c9eefd0ba7bb621ea399dadfd374968689817a06))
* **core:** enhance automation ([96438f7](https://github.com/dev-claw/vripper-project/commit/96438f72123f5bbe9bb58982e44bd86e758e6d70))
* **core:** limit memory use and optimize image cache ([c9703db](https://github.com/dev-claw/vripper-project/commit/c9703dbeb7315777b3ba6810ae040561b50227dd))
* **core:** user author instead of postedBy ([556a946](https://github.com/dev-claw/vripper-project/commit/556a946b5ab2c04cc8eb91fde723b76a85e319bf))
* **web:** update web and web-ui ([a71f98f](https://github.com/dev-claw/vripper-project/commit/a71f98f0cd523bfc3c265b19533fef240cb3beb5))
* **web:** update web and web-ui ([aeba243](https://github.com/dev-claw/vripper-project/commit/aeba2439ac972824a430acdf5169227233855609))


### Bug Fixes

* **core:** clear posts ([c743663](https://github.com/dev-claw/vripper-project/commit/c743663087dc2a813b93677c5b74f95c6398dbaf))
* **core:** fix concurrency bugs ([5fc89e9](https://github.com/dev-claw/vripper-project/commit/5fc89e9c1e8c86d81e1d5426c155080cd1eed014))
* **core:** fix download bugs ([5ff6841](https://github.com/dev-claw/vripper-project/commit/5ff6841cc7b652a117e412dcd9a327065e1e4ae1))
* **core:** fix performance bugs ([4a5b081](https://github.com/dev-claw/vripper-project/commit/4a5b08128ff38c518e0e5e3fcfab6e8b9a0b8b96))
* **core:** fix performance bugs ([d66336c](https://github.com/dev-claw/vripper-project/commit/d66336c31f804b039991bb710d250d39740139bb))

## [7.1.0](https://github.com/dev-claw/vripper-project/compare/7.0.0...7.1.0) (2026-11-27)


### Features

* **core:** add Organize by site option ([5ebaa42](https://github.com/dev-claw/vripper-project/commit/5ebaa42413a0e08a63f249fc10839d5cde8bb638)), closes [#335](https://github.com/dev-claw/vripper-project/issues/335)
* **gui:** build a lightweight gui library ([da43823](https://github.com/dev-claw/vripper-project/commit/da4382391c46da309258a20825fb19111fcbbd35))
* **gui:** fields grid alignment ([4f58422](https://github.com/dev-claw/vripper-project/commit/4f58422852e194477ea477b80fbb936db02f8f2b))
* **gui:** prefer native image decoder ([d91b4ef](https://github.com/dev-claw/vripper-project/commit/d91b4efd72b0fe2c9b4151b17b6a3a1f200019bf))
* **gui:** ui/ux enhancements ([50f5765](https://github.com/dev-claw/vripper-project/commit/50f57652c8b5e8d890736f1d1e42f1e04a54ff8e))
* **mobile:** Enhance UX ([77546e4](https://github.com/dev-claw/vripper-project/commit/77546e4811a45b461d36fe45fca0d25157700b14))


### Bug Fixes

* **core:** fix case only rename ([684f7bd](https://github.com/dev-claw/vripper-project/commit/684f7bde1ff2c475cbe0917f21acf2aef2c945a6)), closes [#273](https://github.com/dev-claw/vripper-project/issues/273)
* **core:** fix sanitize function ([4c901b0](https://github.com/dev-claw/vripper-project/commit/4c901b0c36511aadb10bfc35d0bd4b4b2309008f))
* **core:** prevent database lock ([cdef10a](https://github.com/dev-claw/vripper-project/commit/cdef10a59efb94d5bd9a1e9458af37effdbaa132))
* **core:** status ordering issue ([51ccc45](https://github.com/dev-claw/vripper-project/commit/51ccc45c444766730275dd955b8c3a14b0f2d79b))
* **gui:** fix some leaks ([ea0deb6](https://github.com/dev-claw/vripper-project/commit/ea0deb67ec3503eeb0382979d8b176cb9f6110c5))
* **gui:** macos windows size issue ([2dab922](https://github.com/dev-claw/vripper-project/commit/2dab92200962dc591d995690663127731bd3fca8)), closes [#379](https://github.com/dev-claw/vripper-project/issues/379)
* **gui:** provide platform specific gui jar ([76164b9](https://github.com/dev-claw/vripper-project/commit/76164b91fde3500246feb2ea604fcddfb1bb6b75))

## [7.0.0](https://github.com/dev-claw/vripper-project/compare/6.12.0...7.0.0) (2026-11-19)


### ⚠ BREAKING CHANGES

* App automation ([#373](https://github.com/dev-claw/vripper-project/issues/373))
* App overhaul ([#359](https://github.com/dev-claw/vripper-project/issues/359))

### Features

* add android client ([10de718](https://github.com/dev-claw/vripper-project/commit/10de718dd0b5e0eace3b6963fec80993f8d6dd4c))
* add android client ([fb23f9a](https://github.com/dev-claw/vripper-project/commit/fb23f9ad05f984636c251b6d4d86decad1a7cbc1))
* add android client ([41323e6](https://github.com/dev-claw/vripper-project/commit/41323e640ed808efdae683edee39648b295b6084))
* App automation ([#373](https://github.com/dev-claw/vripper-project/issues/373)) ([e871a54](https://github.com/dev-claw/vripper-project/commit/e871a5420e650e0121f00fd8a262792da14d53fb)), closes [#369](https://github.com/dev-claw/vripper-project/issues/369)
* App overhaul ([#359](https://github.com/dev-claw/vripper-project/issues/359)) ([8815fda](https://github.com/dev-claw/vripper-project/commit/8815fda8865cd59ba64d3a8e53f3ea6646d5db13)), closes [#357](https://github.com/dev-claw/vripper-project/issues/357)
* GUI enhancements ([#365](https://github.com/dev-claw/vripper-project/issues/365)) ([acff379](https://github.com/dev-claw/vripper-project/commit/acff379e6c6b6caf8a3c712c742ba6a1880ec822)), closes [#362](https://github.com/dev-claw/vripper-project/issues/362)
* log revamp ([e271a0a](https://github.com/dev-claw/vripper-project/commit/e271a0a9d16cea053430db4a08105ce924da2ce8))
* support v2 api ([b7d43b2](https://github.com/dev-claw/vripper-project/commit/b7d43b26a7d633879f002deb5a32fb14eaec25a9))
* support v2 api ([03b649e](https://github.com/dev-claw/vripper-project/commit/03b649e52646ef806e17e4b4b36b57d06e9b785e))


### Bug Fixes

* **imx:** support new website layout ([cf64a9c](https://github.com/dev-claw/vripper-project/commit/cf64a9cfbc19707e46010a95c04a1db2d6e6facb))
