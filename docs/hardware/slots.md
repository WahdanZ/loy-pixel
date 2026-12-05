# Program slot map

The display stores numbered programs. LOY Pixel reserves them like this (defined once at the top of
`loy_pixel/server.py`):

| Slot | Storage | Used for |
|---|---|---|
| 1, 2 | Flash | Live content, double-buffered: upload to the hidden one, then switch |
| 3 | RAM | Temporary alerts (`/api/notify`, game blank screen). Deleted before and after use |
| 4–8 | Flash | Reserved for on-display schedules (experimental, off by default) |
| 9 | Flash | Benchmarks (*Developer → Transfer*) |

*Developer → Programs* asks the display which slots hold content (TLV `0x35` `pgm_key`) and what its
play queue is (TLV `0x36` `pgm_play`). That read is based on a third-party decode of the vendor app
(insanemal/popledder) and is marked unverified until tested on hardware by LOY Pixel.
