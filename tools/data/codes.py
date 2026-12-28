"""Makes app/src/main/assets/codes.txt: python3 codes.py <OBDex>/data/generic codes.txt
Titles: OBDex (CC0-1.0). The plain meanings below are Hejje's own, one for each family of codes, so a code
without a family is shown with its title alone. A code that is not in the file belongs to the car's maker."""
import glob, re, sys, yaml

FAMILIES = [
    (r'Lost Communication|Communication Bus|Invalid Data Received|Software Incompatib', 'Two of the car\'s computers do not hear each other as they should. Often wiring, a weak battery or one unit switched off.'),
    (r'Misfire', 'One or more cylinders are not burning their fuel properly. The engine may shake or lose power. A flashing lamp means the catalytic converter can be damaged.'),
    (r'System Too Lean', 'The engine gets too much air for its fuel. Often an air leak, a dirty air flow sensor or low fuel pressure.'),
    (r'System Too Rich', 'The engine gets too much fuel for its air. Often a leaking injector, high fuel pressure or a faulty sensor.'),
    (r'Fuel Trim', 'The engine has to correct its mix of fuel and air further than it should.'),
    (r'(Catalyst|Catalytic).*(Efficiency)', 'The catalytic converter cleans the exhaust less than it should. It may be worn, or a sensor beside it misleads.'),
    (r'(Particulate Filter|DPF|GPF).*(Restriction|Accumulation|Soot|Ash|Regeneration)|Regeneration', 'The filter that catches soot is filling up or could not clean itself. A longer drive at a steady speed often helps it.'),
    (r'Particulate (Filter|Matter)|DPF|GPF', 'Something about the filter that catches soot, or a sensor on it.'),
    (r'Reductant|NOx|SCR|DEF|NH3', 'Something about the system that cleans nitrogen oxides from the exhaust, on diesels usually with AdBlue.'),
    (r'EVAP|Evaporative|Purge|Vent Valve|Fuel Cap|Filler Cap', 'Something about the system that keeps fuel vapour from escaping the tank. A loose or worn fuel cap is a common cause.'),
    (r'(HO2S|O2 Sensor|A/F Sensor|Oxygen Sensor)', 'Something about an oxygen sensor in the exhaust, or its wiring. The engine uses it to set how much fuel it burns.'),
    (r'EGR|Exhaust Gas Recirculation', 'Something about the valve that leads some exhaust back into the engine. It often clogs with soot.'),
    (r'Glow Plug', 'Something about a glow plug or its control, which warms a diesel for a cold start.'),
    (r'Thermostat', 'The engine warms up more slowly than it should. Often a thermostat that stays open.'),
    (r'(Hybrid|EV|Traction) .*Battery|Battery Pack|HV Battery', 'Something about the high-voltage battery of a hybrid or electric car. Leave it to a workshop.'),
    (r'Drive Motor|Generator Position|Inverter|Hybrid|HV |High Voltage|DC/DC|On-Board Charger|Battery Charg|Charger|Contactor', 'Something about the electric drive or its power supply. The high voltage is dangerous; leave it to a workshop.'),
    (r'Coolant Temperature|Engine Coolant', 'Something about the temperature of the cooling water, its sensor or its flow. If the gauge runs high, stop and let the engine cool.'),
    (r'Oil Pressure', 'Something about the oil pressure or its sensor. If the oil lamp is on, stop the engine and check the oil.'),
    (r'Oil (Temperature|Level|Quality)|Engine Oil', 'Something about the engine oil or the sensor that watches it.'),
    (r'Overboost', 'The turbocharger gives more pressure than the engine asked for.'),
    (r'Underboost', 'The turbocharger gives less pressure than the engine asked for. Often a leaking hose, and less power.'),
    (r'Turbo|Supercharger|Boost|Wastegate|Charge Air', 'Something about the turbocharger, or the pressure it makes.'),
    (r'(Mass or Volume|Mass|Volume) Air Flow|Air Flow Sensor', 'Something about the sensor that measures the air going into the engine. It is often only dirty.'),
    (r'(Manifold|Barometric).*Pressure', 'Something about the sensor that measures air pressure in the intake, or an air leak there.'),
    (r'Intake Air Temperature|Ambient Air Temperature|Air Temperature', 'Something about a sensor that measures air temperature, or its wiring.'),
    (r'Throttle|Pedal', 'Something about the throttle or the accelerator pedal\'s sensor. The car may limit its power to stay safe.'),
    (r'Crankshaft.*Camshaft|Camshaft.*Crankshaft|Timing Over|Valve Timing|Camshaft Position.*(Actuator|Timing)', 'The valves do not open at the moment the engine expects. Often old oil, a worn chain or belt, or a stuck adjuster.'),
    (r'Crankshaft|Camshaft|Engine Speed', 'Something about a sensor that tells the engine where its shafts are. It can make starting hard or stall the engine.'),
    (r'Knock', 'Something about the sensor that listens for fuel burning too early.'),
    (r'Ignition Coil|Coil|Spark', 'Something about the spark for a cylinder: its coil or its wiring.'),
    (r'Injector|Injection', 'Something about the injection of fuel into a cylinder, or its wiring.'),
    (r'Fuel (Rail|Pressure|Pump|Volume|Delivery)|Fuel Rail', 'Something about the fuel supply: its pump, its pressure or a filter. The engine may lose power.'),
    (r'Fuel (Level|Tank|Gauge|Sensor|Temperature|Composition)', 'Something about a sensor on the fuel tank or the fuel.'),
    (r'Secondary Air', 'Something about the pump that blows air into the exhaust after a cold start.'),
    (r'Idle', 'The engine does not hold its idle speed as it should.'),
    (r'Vehicle Speed', 'The speed signal is missing or makes no sense. The speedometer and the gearbox may use it.'),
    (r'System Voltage|Battery|Alternator|Generator|Charging System', 'Something about the 12-volt battery or the alternator that charges it.'),
    (r'Transmission|Gear|Clutch|Torque Converter|Shift|Friction Element|Input Shaft|Output Shaft|Turbine', 'Something about the gearbox or a sensor in it.'),
    (r'Wheel Speed|ABS|Brake|Stability|Yaw|Steering', 'Something about the brakes, steering or stability control. Have it looked at soon.'),
    (r'Airbag|Deployment|Restraint|Seat ?[Bb]elt|Squib|Pretensioner|Crash|Side Impact|Frontal', 'Something about the airbags or seat belts. They may not work in a crash; leave it to a workshop.'),
    (r'^(Internal )?Control Module|Processor|Control Module (Memory|Performance|Programming|Software)|Internal Control Module', 'One of the car\'s computers found a fault in itself. A weak battery can cause it too.'),
    (r'Cooling Fan|Fan \d', 'Something about the fan that cools the engine.'),
    (r'Exhaust', 'Something about the exhaust or a sensor in it.'),
    (r'Starter', 'Something about the starter motor or its wiring.'),
    (r'A/C|Air Conditioning|Refrigerant', 'Something about the air conditioning. It does not harm the engine.'),
]

def main(source, target):
    titles = {}
    for f in sorted(glob.glob(source + '/*.yaml')):
        for e in yaml.load(open(f), Loader=getattr(yaml, 'CSafeLoader', yaml.SafeLoader)):
            if re.fullmatch(r'[PCBU][0-9A-F]{4}', e['code']) and e['title'].get('en'):
                titles[e['code']] = re.sub(r'\s+', ' ', e['title']['en']).strip()
    lines = [t for _, t in FAMILIES] + ['']
    n = 0
    for code in sorted(titles):
        k = next((i for i, (r, _) in enumerate(FAMILIES) if re.search(r, titles[code])), None)
        n += k is not None
        lines.append(f"{code}{'' if k is None else k}\t{titles[code]}")
    open(target, 'w').write('\n'.join(lines))
    print(len(titles), 'codes,', n, 'with a meaning')

if __name__ == '__main__':
    main(*sys.argv[1:])
