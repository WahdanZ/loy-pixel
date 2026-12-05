# Flash wear

Every live upload writes a program to the display's flash memory (slots 1 and 2 alternate). Flash
cells survive a limited number of erase cycles. The exact chip and its rating are unknown, so LOY Pixel
avoids frequent automatic writes:

- **Playlist:** at least 10 minutes per item (default 30).
- **Weather clock:** refreshes at most every 10 minutes (default 30), and only while it is on screen.
  If the rendered image did not change, nothing is written.
- **Hardware clocks** tick on the display itself, so showing the time costs one upload, not one per minute.
- **Schedule rules** write once when a rule starts.

Manual sends are not limited. At one automatic write every 10 minutes, a display gets about 52,000
writes a year spread over two slots. Rough guide only, not a measured limit.
