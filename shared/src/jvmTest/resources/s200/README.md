# S200 JVM fixtures

These reduced responses cover the Orange Morocco firmware's command and field shapes.
The NSA fixture retains the reported n28 band and signal measurements. The 4G-only
fixture is derived from the LTE capture for the transition test. The populated
client fixture combines two separate captures. It uses the observed DHCP and
radio interfaces `wlan1` / `ra0` for 2.4 GHz and `wlan0-rai1` / `rai1` for 5 GHz.
The tests also exercise an empty radio table encoded as a string.

Client names, SSIDs, serial and cell identifiers, byte totals, and connection times
are synthetic. MAC addresses use the locally administered prefix `02`, and IP
addresses come from the documentation block `192.0.2.0/24`. The fixtures contain
no router credentials or session data. The public redacted captures are maintained
separately and are not inputs to these tests.

The Wi-Fi fixtures preserve the observed field types and shared-network shape. CMD
1003 reports plain names and the radio switches. CMD 2/211 report Base64 names and
the shared key, plus the other radio's stored key. All keys are synthetic. The
literal test name `VGVzdA==` also parses as Base64, so an accidental decode of the
plain CMD 1003 name is detected by the tests.
