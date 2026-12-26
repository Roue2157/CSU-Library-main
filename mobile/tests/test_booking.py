import shutil
import subprocess
import unittest
from pathlib import Path


class BookingPage(unittest.TestCase):
    @unittest.skipUnless(shutil.which("node"), "Node.js is optional")
    def test_h5_sequence_and_safety(self):
        subprocess.run(["node", "--test", "tests/booking.test.cjs"],
                       cwd=Path(__file__).resolve().parents[1], check=True, timeout=20)

    @unittest.skipUnless(shutil.which("node"), "Node.js is optional")
    def test_current_reservation_status(self):
        subprocess.run(["node", "--test", "tests/reservation.test.cjs"],
                       cwd=Path(__file__).resolve().parents[1], check=True, timeout=20)
