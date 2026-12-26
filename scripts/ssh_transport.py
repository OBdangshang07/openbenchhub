"""Project SSH transport through an active physical Windows IPv4 interface.

ProxyCommand stdout is exclusively wire data. OpenSSH retains host-key checking
and authentication; no global proxy, route or SSH configuration is changed.
"""
import argparse
import ipaddress
import json
import os
import socket
import struct
import subprocess
import sys
import threading


def physical_interface():
    command=r'''
$ErrorActionPreference='Stop'
$obhRows=@(foreach($obhAdapter in (Get-NetAdapter -Physical | Where-Object Status -eq 'Up')) {
  $obhRoute=Get-NetRoute -AddressFamily IPv4 -InterfaceIndex $obhAdapter.ifIndex -DestinationPrefix '0.0.0.0/0' -ErrorAction SilentlyContinue | Sort-Object RouteMetric | Select-Object -First 1
  if($obhRoute) { $obhMetric=(Get-NetIPInterface -AddressFamily IPv4 -InterfaceIndex $obhAdapter.ifIndex).InterfaceMetric; [pscustomobject]@{index=[int]$obhAdapter.ifIndex;metric=[int]$obhMetric+[int]$obhRoute.RouteMetric} }
})
ConvertTo-Json -Compress -InputObject $obhRows
'''
    result=subprocess.run(['powershell.exe','-NoProfile','-NonInteractive','-Command',command],capture_output=True,text=True,timeout=15)
    if result.returncode:raise RuntimeError('Could not inspect physical network interfaces')
    rows=json.loads(result.stdout)
    if not rows:raise RuntimeError('No active physical IPv4 default route; specify --interface explicitly')
    return min(rows,key=lambda row:row['metric'])['index']


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--interface',type=int)
    parser.add_argument('--host',default='152.175.246.30');parser.add_argument('--print-interface',action='store_true');args=parser.parse_args()
    if os.name!='nt':raise SystemExit('Use ordinary OpenSSH on non-Windows hosts')
    address=str(ipaddress.IPv4Address(args.host));index=args.interface or physical_interface()
    if index<=0:raise ValueError('Physical interface index must be positive')
    if args.print_interface:print(json.dumps({'interfaceIndex':index,'globalConfigurationChanged':False}));return
    import msvcrt
    msvcrt.setmode(sys.stdin.fileno(),os.O_BINARY);msvcrt.setmode(sys.stdout.fileno(),os.O_BINARY)
    connection=socket.socket(socket.AF_INET,socket.SOCK_STREAM)
    connection.setsockopt(socket.IPPROTO_IP,31,struct.pack('!I',index));connection.settimeout(15)
    connection.connect((address,22));connection.settimeout(None)
    def upload():
        try:
            while data:=os.read(sys.stdin.fileno(),65536):connection.sendall(data)
            connection.shutdown(socket.SHUT_WR)
        except OSError:pass
    threading.Thread(target=upload,daemon=True).start()
    try:
        while data:=connection.recv(65536):sys.stdout.buffer.write(data);sys.stdout.buffer.flush()
    finally:connection.close()


if __name__=='__main__':main()
